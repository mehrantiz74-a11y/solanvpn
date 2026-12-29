package com.solanvpn.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.solanvpn.app.MainActivity
import com.solanvpn.app.R
import com.solanvpn.app.data.VpnFiles
import kotlinx.coroutines.flow.first
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SolanVpnService : VpnService() {
    private val thread = HandlerThread("solan-vpn-worker")
    private lateinit var worker: Handler
    private val machine = VpnStateMachine()
    private var controller: CoreController? = null
    private var tun: ParcelFileDescriptor? = null
    private var client: Messenger? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var sessionUp = 0L
    private var sessionDown = 0L
    private var connectedAt = 0L
    private var title = "SolanVPN"
    private var mode = "proxy"
    private var message = ""
    private var failures = 0
    private var failoverHops = 0
    private val failoverTried = LinkedHashSet<Long>()
    private var failoverCurrent: Long? = null
    private var failureWindow = 0L
    private var lastDown = 0L
    private var lastUp = 0L
    private var lastDownSpeed = 0L
    private var lastUpSpeed = 0L
    private var lastSpeedAt = 0L
    private var lastPingAt = 0L
    private val generation = AtomicInteger(0)
    private val cancelConnect = AtomicBoolean(false)
    private val gate = Any()
    private var connectStartedAt = 0L
    private var lastFlushAt = 0L
    private var statusSeq = 0L
    /** Delayed reconnect scheduled after the core stopped; cancelled by any manual stop. */
    private var pendingReconnect: Runnable? = null
    private var lastNotifText: String? = null

    private lateinit var incoming: Messenger

    private fun bindMessenger() {
        incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
            // Copy before the Handler recycles the Message. Reading replyTo or data
            // later on the worker thread drops the UI client and leaves the screen on قطع است.
            val what = msg.what
            val reply = msg.replyTo
            val data = msg.data?.let { Bundle(it) } ?: Bundle()
            if (what == DISCONNECT) {
                cancelNow()
            }
            worker.post {
                when (what) {
                    REGISTER, QUERY -> {
                        if (reply != null) client = reply
                        push()
                    }
                    CONNECT -> connect(data)
                    DISCONNECT -> disconnect(user = true)
                }
            }
            true
        })
    }

    override fun onCreate() {
        super.onCreate()
        com.solanvpn.app.CrashGuard.install(this)
        thread.start()
        worker = Handler(thread.looper)
        bindMessenger()
        ensureChannel()
        worker.post {
            if (VpnFiles.desired(this) != null) publish(VpnPhase.Connecting, "")
            else publish(VpnPhase.Disconnected, "")
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action == SERVICE_INTERFACE) return super.onBind(intent)
        return incoming.binder
    }

    override fun onRevoke() {
        worker.post { disconnect(user = true) }
        super.onRevoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelNow()
            worker.post { disconnect(user = true) }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH) {
            worker.post {
                if (machine.phase == VpnPhase.Connected || machine.phase == VpnPhase.Connecting) {
                    promote(statusText())
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }
        promote("در حال آماده‌سازی")
        worker.post {
            val saved = VpnFiles.desired(this)
            if (saved == null) return@post
            val idle = machine.phase == VpnPhase.Disconnected || machine.phase == VpnPhase.Error
            val waiting = machine.phase == VpnPhase.Connecting && tun == null
            if (idle || waiting || intent?.action == ACTION_CONNECT) connect(bundleOf(saved))
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val phase = machine.phase
        if (phase != VpnPhase.Connected && phase != VpnPhase.Connecting) {
            super.onTaskRemoved(rootIntent)
            return
        }
        worker.post {
            val current = machine.phase
            if (current == VpnPhase.Connected || current == VpnPhase.Connecting) {
                promote(if (current == VpnPhase.Connected) statusText() else "در حال اتصال")
            }
        }
    }

    override fun onDestroy() {
        cancelNow()
        harvestStats()
        // Never do blocking network I/O on the main thread (NetworkOnMainThreadException).
        // Final best-effort report runs on its own background thread.
        val app = applicationContext
        Thread({
            try {
                val result = UsageFlush.flush(app)
                if (result.disconnect) VpnFiles.clearDesired(app)
            } catch (_: Throwable) {
            }
        }, "solan-usage-final-flush").start()
        worker.post {
            unregisterNet()
        }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun connect(data: Bundle) {
        cancelPendingReconnect()
        val replace = data.getBoolean(EXTRA_REPLACE, false)
        if (!replace && (machine.phase == VpnPhase.Connected || (machine.phase == VpnPhase.Connecting && tun != null))) {
            push()
            return
        }
        cancelConnect.set(false)
        if (machine.phase == VpnPhase.Connected || (machine.phase == VpnPhase.Connecting && replace)) {
            if (!machine.requestReload()) return
            generation.incrementAndGet()
            harvestStats()
            stopCore()
            closeTun()
            unregisterNet()
            connectedAt = 0L
        } else if (machine.phase != VpnPhase.Connecting && !machine.requestConnect()) {
            return
        }
        val token = generation.incrementAndGet()
        sessionUp = 0L
        sessionDown = 0L
        connectStartedAt = SystemClock.elapsedRealtime()
        message = ""
        title = data.getString(EXTRA_TITLE) ?: "SolanVPN"
        mode = data.getString(EXTRA_MODE) ?: "proxy"
        promote("در حال اتصال")
        push()
        try {
            CoreBridge.ensure(this)
            val config = data.getString(EXTRA_CONFIG).orEmpty()
            if (config.isBlank()) throw IllegalStateException("کانفیگ خالی است")
            val dns = data.getStringArrayList(EXTRA_DNS) ?: arrayListOf("1.1.1.1")
            val excluded = data.getStringArrayList(EXTRA_EXCLUDED) ?: arrayListOf()
            val allowed = data.getStringArrayList(EXTRA_ALLOWED) ?: arrayListOf()
            val established = openTun(dns, excluded, allowed) ?: throw IllegalStateException("اجازهٔ VPN داده نشده است")
            synchronized(gate) { tun = established }
            val core = controller ?: CoreBridge.open(callbacks()).also { controller = it }
            if (!startCore(core, config, established.fd, token)) {
                if (cancelConnect.get() || generation.get() != token) return
                throw IllegalStateException(VpnConnectPolicy.TIMEOUT_MESSAGE)
            }
            if (cancelConnect.get() || generation.get() != token) return
            connectedAt = SystemClock.elapsedRealtime()
            if (!machine.markConnected()) return
            failures = 0
            failoverHops = 0
            failoverTried.clear()
            failoverCurrent = null
            registerNet()
            val account = UsageFlush.flush(this)
            if (account.disconnect) {
                stopForAccount(account.message)
                return
            }
            com.solanvpn.app.data.VpnRuntime.patch(this) { it.copy(lastConnected = true) }
            promote(statusText())
            push()
            lastFlushAt = SystemClock.elapsedRealtime()
            worker.post { poll(token) }
        } catch (error: Throwable) {
            if (cancelConnect.get() || generation.get() != token) return
            noteFailure()
            message = persianError(error)
            harvestStats()
            stopCore()
            closeTun()
            machine.fail()
            promote(message)
            push()
            val account = UsageFlush.flush(this)
            if (account.disconnect) {
                stopForAccount(account.message)
                return
            }
            val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
            // Stop before trying another server, otherwise a failover that keeps
            // "succeeding" (port open, config broken) loops forever.
            if (failures >= MAX_FAILURES || failoverHops >= MAX_FAILURES) {
                VpnFiles.clearDesired(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            if (runtime.failover && tryFailover()) return
            // No failover (disabled, or no other server worked): do not leave the
            // foreground service and its notification stuck on a failed connect.
            VpnFiles.clearDesired(this)
            stopForeground(STOP_FOREGROUND_REMOVE)
            lastNotifText = null
            stopSelf()
        }
    }

    private fun startCore(core: CoreController, config: String, fd: Int, token: Int): Boolean {
        val done = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val starter = Thread({
            try {
                core.startLoop(config, fd)
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.set(true)
            }
        }, "solan-xray-start")
        starter.start()
        val deadline = connectStartedAt + VpnConnectPolicy.TIMEOUT_MS
        while (!done.get()) {
            if (cancelConnect.get() || generation.get() != token) {
                stopCore()
                starter.join(1_500L)
                return false
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                stopCore()
                starter.join(1_500L)
                throw IllegalStateException(VpnConnectPolicy.TIMEOUT_MESSAGE)
            }
            try {
                Thread.sleep(40L)
            } catch (_: InterruptedException) {
                return false
            }
        }
        failure.get()?.let { throw it }
        return !cancelConnect.get() && generation.get() == token
    }

    private fun disconnect(user: Boolean) {
        cancelPendingReconnect()
        harvestStats()
        if (user) {
            VpnFiles.clearDesired(this)
            com.solanvpn.app.data.VpnRuntime.patch(this) { it.copy(lastConnected = false) }
        }
        stopCore()
        closeTun()
        unregisterNet()
        machine.markDisconnected()
        message = ""
        connectedAt = 0L
        connectStartedAt = 0L
        failoverHops = 0
        failoverTried.clear()
        failoverCurrent = null
        push()
        UsageFlush.flush(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        lastNotifText = null
        stopSelf()
    }

    /** Account exhausted/expired/disabled or device blocked: tear the tunnel down now. */
    private fun stopForAccount(reason: String) {
        cancelPendingReconnect()
        cancelConnect.set(true)
        generation.incrementAndGet()
        harvestStats()
        stopCore()
        closeTun()
        unregisterNet()
        VpnFiles.clearDesired(this)
        machine.fail()
        message = reason.ifBlank { UsageFlush.DEFAULT_REJECTION }
        connectedAt = 0L
        push()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun poll(token: Int) {
        if (token != generation.get() || machine.phase != VpnPhase.Connected) return
        harvestStats()
        if (SystemClock.elapsedRealtime() - lastFlushAt >= 30_000L) {
            lastFlushAt = SystemClock.elapsedRealtime()
            val account = UsageFlush.flush(this)
            if (account.disconnect) {
                stopForAccount(account.message)
                return
            }
        }
        if (controller?.isRunning == false) {
            message = "هستهٔ اتصال متوقف شد"
            machine.fail()
            harvestStats()
            closeTun()
            push()
            val account = UsageFlush.flush(this)
            if (account.disconnect) {
                stopForAccount(account.message)
                return
            }
            val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
            val saved = if (runtime.reconnectDrop) VpnFiles.desired(this) else null
            if (saved != null) {
                cancelPendingReconnect()
                val reconnect = Runnable {
                    pendingReconnect = null
                    // The user may have pressed disconnect during the 1.2 s delay.
                    if (!cancelConnect.get()) connect(bundleOf(saved))
                }
                pendingReconnect = reconnect
                worker.postDelayed(reconnect, 1200L)
            } else {
                // Not recoverable: do not leave the foreground notification stuck.
                VpnFiles.clearDesired(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return
        }
        maybePingAlert()
        // Refresh the notification text only; do not call startForeground every second.
        updateNotification(statusText())
        push()
        worker.postDelayed({ poll(token) }, 1000L)
    }

    private fun openTun(dns: List<String>, excluded: List<String>, allowed: List<String>): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress("10.188.0.2", 32)
            .addRoute("0.0.0.0", 0)
        runCatching {
            builder.addAddress("fd00:1:fd00::1", 128)
            builder.addRoute("::", 0)
        }
        val resolvers = dns.filter { it.isNotBlank() }.ifEmpty { listOf("1.1.1.1") }
        resolvers.forEach { builder.addDnsServer(it) }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        if (allowed.isNotEmpty()) {
            allowed.forEach { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                } catch (_: Throwable) {
                }
            }
        } else {
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: Throwable) {
            }
            excluded.forEach { pkg ->
                if (pkg.isBlank() || pkg == packageName) return@forEach
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Throwable) {
                }
            }
        }
        return builder.establish()
    }

    private fun callbacks() = object : CoreCallbackHandler {
        override fun startup(): Long = 0
        override fun shutdown(): Long = 0
        override fun onEmitStatus(code: Long, text: String?): Long {
            if (!text.isNullOrBlank()) message = text
            return 0
        }
    }

    private fun registerNet() {
        unregisterNet()
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val created = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                worker.post {
                    if (machine.phase == VpnPhase.Connected) {
                        message = "شبکه قطع شد"
                        push()
                    }
                }
            }

            override fun onAvailable(network: Network) {
                worker.post {
                    if (machine.phase == VpnPhase.Connected && message == "شبکه قطع شد") {
                        message = ""
                        push()
                    }
                }
            }
        }
        try {
            manager.registerNetworkCallback(request, created)
            callback = created
        } catch (_: Throwable) {
        }
    }

    private fun unregisterNet() {
        val current = callback ?: return
        callback = null
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(current)
        } catch (_: Throwable) {
        }
    }

    private fun closeTun() {
        synchronized(gate) {
            try {
                tun?.close()
            } catch (_: Throwable) {
            }
            tun = null
        }
    }

    private fun stopCore() {
        synchronized(gate) {
            try {
                controller?.stopLoop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun cancelPendingReconnect() {
        pendingReconnect?.let { worker.removeCallbacks(it) }
        pendingReconnect = null
    }

    private fun harvestStats() {
        try {
            val raw = synchronized(gate) { controller?.queryAllOutboundTrafficStats().orEmpty() }
            val (up, down) = UsageLedger.parseDeltas(raw)
            if (up > 0L || down > 0L) {
                synchronized(gate) {
                    sessionUp += up
                    sessionDown += down
                }
                UsageLedger.add(this, up, down)
            }
        } catch (_: Throwable) {
        }
    }

    private fun cancelNow() {
        cancelPendingReconnect()
        cancelConnect.set(true)
        generation.incrementAndGet()
        harvestStats()
        stopCore()
        closeTun()
    }

    private fun noteFailure() {
        val now = SystemClock.elapsedRealtime()
        // Failover hops are never reset by this window, so the chain stays bounded
        // even when each attempt takes longer than the window (25 s timeout).
        if (now - failureWindow > 60_000L && failoverHops == 0) {
            failureWindow = now
            failures = 0
        }
        failures += 1
    }

    private fun push() {
        statusSeq = System.currentTimeMillis()
        val status = VpnStatus(
            phase = machine.phase,
            message = message,
            mode = mode,
            title = title,
            up = sessionUp,
            down = sessionDown,
            since = if (machine.phase == VpnPhase.Connected) connectedAt else 0L,
            seq = statusSeq,
            at = statusSeq,
        )
        try {
            VpnStatusStore.write(this, status)
        } catch (_: Throwable) {
        }
        val target = client ?: return
        val bundle = Bundle().apply {
            putString("phase", status.phase.name)
            putString("message", status.message)
            putString("mode", status.mode)
            putString("title", status.title)
            putLong("up", status.up)
            putLong("down", status.down)
            putLong("since", status.since)
            putLong("seq", status.seq)
            putLong("at", status.at)
        }
        val msg = Message.obtain(null, STATUS)
        msg.data = bundle
        try {
            target.send(msg)
        } catch (_: Throwable) {
            client = null
        }
    }

    private fun publish(phase: VpnPhase, text: String) {
        message = text
        when (phase) {
            VpnPhase.Disconnected -> machine.markDisconnected()
            VpnPhase.Connecting -> {
                if (machine.phase == VpnPhase.Disconnected || machine.phase == VpnPhase.Error) machine.requestConnect()
            }
            else -> Unit
        }
        push()
    }

    private fun persianError(error: Throwable): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("کانفیگ") -> raw
            raw.contains("اجازه") -> raw
            raw.contains("۲۵ ثانیه") || raw.contains("۱۲ ثانیه") -> raw
            raw.isBlank() -> "اتصال برقرار نشد"
            else -> "اتصال برقرار نشد: $raw"
        }
    }

    private fun statusText(): String {
        val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
        val elapsed = if (connectedAt == 0L) 0L else SystemClock.elapsedRealtime() - connectedAt
        val total = elapsed / 1000
        val clock = "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
        if (!runtime.notifySpeed) return if (runtime.notifyChrono) title else "$title  $clock"
        val seconds = ((SystemClock.elapsedRealtime() - lastSpeedAt).coerceAtLeast(1L)) / 1000.0
        val downSpeed = ((sessionDown - lastDown).coerceAtLeast(0L) / seconds).toLong()
        val upSpeed = ((sessionUp - lastUp).coerceAtLeast(0L) / seconds).toLong()
        if (SystemClock.elapsedRealtime() - lastSpeedAt >= 2000L) {
            lastDown = sessionDown
            lastUp = sessionUp
            lastSpeedAt = SystemClock.elapsedRealtime()
            lastDownSpeed = downSpeed
            lastUpSpeed = upSpeed
        }
        val volume = formatBytes(sessionDown + sessionUp)
        val speed = "↓ ${formatBytes(lastDownSpeed)}/s  ↑ ${formatBytes(lastUpSpeed)}/s"
        return if (runtime.notifyChrono) "$title  $speed  $volume" else "$title  $clock  $speed  $volume"
    }

    private fun formatBytes(bytes: Long): String {
        val value = bytes.coerceAtLeast(0L).toDouble()
        return when {
            value < 1024 -> "${value.toInt()} B"
            value < 1024 * 1024 -> "%.1f KB".format(value / 1024)
            else -> "%.1f MB".format(value / (1024 * 1024))
        }
    }

    private fun maybePingAlert() {
        val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
        if (!runtime.pingAlert) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPingAt < 4000L) return
        lastPingAt = now
        val host = VpnFiles.desired(this)?.optJSONArray("dns")?.optString(0).orEmpty().ifBlank { "1.1.1.1" }
        val ms = tcpPing(host, 443)
        if (ms >= runtime.pingLimit) {
            message = "پینگ بالا: ${ms} ms"
        } else if (message.startsWith("پینگ بالا")) {
            message = ""
        }
    }

    private fun tcpPing(host: String, port: Int): Int {
        val started = SystemClock.elapsedRealtime()
        return try {
            java.net.Socket().use { socket ->
                // Keep the probe outside the tunnel even if per-app rules change.
                runCatching { protect(socket) }
                socket.connect(java.net.InetSocketAddress(host, port), 1500)
            }
            (SystemClock.elapsedRealtime() - started).toInt()
        } catch (_: Throwable) {
            9999
        }
    }

    private fun tryFailover(): Boolean {
        return try {
            val session = com.solanvpn.app.data.CacheStore(this).load() ?: return false
            val prefs = kotlinx.coroutines.runBlocking { com.solanvpn.app.data.PrefsStore(this@SolanVpnService).flow.first() }
            // Current server: the one this failover chain last switched to (kept in memory,
            // because the :vpn process must not write the single-process DataStore),
            // otherwise the server the UI selected.
            val current = failoverCurrent ?: prefs.selectedServer
            failoverTried.add(current)
            val candidates = session.servers.filter { it.id != current && it.id !in failoverTried }
            if (candidates.isEmpty()) return false
            val ranked = candidates.map { node ->
                node to tcpPing(node.host, if (node.port > 0) node.port else 443)
            }.filter { it.second in 0 until 9999 }.minByOrNull { it.second }?.first ?: return false
            val link = LinkParser.parse(ranked.configUri) ?: return false
            val dns = prefs.dnsServers
            val domains = if (prefs.sanctionedOnly) prefs.routeDomains else emptyList()
            val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, prefs.allowLan(LanAddress.hotspotUp()), prefs.hotspotPort)
            // Keep the user's "only these apps" list across a server switch.
            val allowed = savedAllowedApps(VpnFiles.desired(this))
            VpnFiles.writeDesired(this, config, "proxy", ranked.name, prefs.excluded.toList(), allowed, dns)
            failoverCurrent = ranked.id
            failoverTried.add(ranked.id)
            failoverHops += 1
            title = ranked.name
            message = "سرور جایگزین: ${ranked.name}"
            worker.post { connect(bundleOf(VpnFiles.desired(this) ?: return@post)) }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun savedAllowedApps(saved: JSONObject?): List<String> {
        val array = saved?.optJSONArray("allowed") ?: return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val pkg = array.optString(i)
            if (pkg.isNotBlank()) result.add(pkg)
        }
        return result
    }

    /**
     * Updates the already-promoted foreground notification without calling
     * startForeground again, and only when the text actually changed.
     */
    private fun updateNotification(text: String) {
        if (text == lastNotifText) return
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, notification(text))
            lastNotifText = text
        } catch (_: Throwable) {
        }
    }

    private fun promote(text: String) {
        try {
            val notification = notification(text)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            lastNotifText = text
        } catch (_: Throwable) {
            message = "اتصال برقرار نشد: سرویس اتصال شروع نشد"
            machine.fail()
            push()
            stopSelf()
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, SolanVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        builder
            .setSmallIcon(com.solanvpn.app.ui.BrandIcons.statusRes(runtime.statusIcon))
            .setContentTitle("صولان وی‌پی‌ان")
            .setContentText(text)
            .setOngoing(machine.phase == VpnPhase.Connected || machine.phase == VpnPhase.Connecting)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "قطع", stop).build())
        if (runtime.notifyChrono && connectedAt > 0L && machine.phase == VpnPhase.Connected) {
            builder.setUsesChronometer(true)
            builder.setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - connectedAt))
            builder.setShowWhen(true)
        } else {
            builder.setUsesChronometer(false)
            builder.setShowWhen(false)
        }
        return builder.build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun bundleOf(json: JSONObject): Bundle {
        val excluded = ArrayList<String>()
        val allowed = ArrayList<String>()
        val ex = json.optJSONArray("excluded") ?: JSONArray()
        val al = json.optJSONArray("allowed") ?: JSONArray()
        for (i in 0 until ex.length()) excluded.add(ex.optString(i))
        for (i in 0 until al.length()) allowed.add(al.optString(i))
        return Bundle().apply {
            putString(EXTRA_CONFIG, json.optString("config"))
            putString(EXTRA_MODE, json.optString("mode"))
            putString(EXTRA_TITLE, json.optString("title"))
            putStringArrayList(EXTRA_EXCLUDED, excluded)
            putStringArrayList(EXTRA_ALLOWED, allowed)
            val dns = ArrayList<String>()
            val savedDns = json.optJSONArray("dns") ?: JSONArray()
            for (i in 0 until savedDns.length()) {
                val server = savedDns.optString(i)
                if (server.isNotBlank()) dns.add(server)
            }
            putStringArrayList(EXTRA_DNS, dns)
            putBoolean(EXTRA_REPLACE, json.optBoolean("replace"))
        }
    }

    companion object {
        const val ACTION_STOP = "com.solanvpn.app.STOP"
        const val ACTION_CONNECT = "com.solanvpn.app.CONNECT"
        const val ACTION_REFRESH = "com.solanvpn.app.REFRESH_NOTIF"
        const val REGISTER = 1
        const val CONNECT = 2
        const val DISCONNECT = 3
        const val STATUS = 4
        const val QUERY = 5
        const val EXTRA_CONFIG = "config"
        const val EXTRA_MODE = "mode"
        const val EXTRA_TITLE = "title"
        const val EXTRA_EXCLUDED = "excluded"
        const val EXTRA_ALLOWED = "allowed"
        const val EXTRA_DNS = "dns"
        const val EXTRA_REPLACE = "replace"
        private const val CHANNEL = "solan_vpn"
        private const val NOTIF_ID = 41
        private const val MAX_FAILURES = 3
    }
}
