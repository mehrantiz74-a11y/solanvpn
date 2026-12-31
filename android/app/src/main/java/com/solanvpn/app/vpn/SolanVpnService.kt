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
    private var currentServerId = 0L
    private var currentAutoSelect = false
    private var currentCountryFilter = ""
    private var currentSanctionedOnly = false
    private val watchdog = WatchdogTracker()
    private val watchdogBusy = AtomicBoolean(false)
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
        // Every startForegroundService() delivery (connect, widget/tile, boot, and the
        // STOP intent sent by VpnBridge.disconnect / WidgetController.disconnect) must be
        // answered with startForeground() before this service stops itself. Otherwise
        // Android kills the :vpn process with ForegroundServiceDidNotStartInTimeException.
        // Promote synchronously here, for STOP and REFRESH too, never later on the worker.
        val stopping = intent?.action == ACTION_STOP
        val active = machine.phase == VpnPhase.Connected || machine.phase == VpnPhase.Connecting
        val promoted = promote(
            when {
                stopping -> "در حال قطع اتصال"
                machine.phase == VpnPhase.Connected -> statusText()
                else -> "در حال آماده‌سازی"
            },
        )
        if (!promoted && stopping) {
            // Could not enter the foreground, but the user asked to stop: still tear down.
            cancelNow()
            worker.post { disconnect(user = true) }
            return START_NOT_STICKY
        }
        if (!promoted) return START_NOT_STICKY
        if (stopping) {
            cancelNow()
            worker.post { disconnect(user = true) }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH) {
            if (!active) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                lastNotifText = null
                stopSelf()
            }
            return START_NOT_STICKY
        }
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
        currentServerId = data.getLong(EXTRA_SERVER_ID, 0L)
        currentAutoSelect = data.getBoolean(EXTRA_AUTO_SELECT, false)
        currentCountryFilter = data.getString(EXTRA_COUNTRY_FILTER).orEmpty()
        currentSanctionedOnly = false
        promote("در حال اتصال")
        push()
        try {
            CoreBridge.ensure(this)
            if (currentAutoSelect && mode == "proxy") {
                connectAutoSelect(data, token)
                return
            }
            val config = data.getString(EXTRA_CONFIG).orEmpty()
            if (config.isBlank()) throw IllegalStateException("کانفیگ خالی است")
            val dns = data.getStringArrayList(EXTRA_DNS) ?: arrayListOf("1.1.1.1")
            val excluded = data.getStringArrayList(EXTRA_EXCLUDED) ?: arrayListOf()
            val allowed = data.getStringArrayList(EXTRA_ALLOWED) ?: arrayListOf()
            val established = openTun(dns, excluded, allowed) ?: throw IllegalStateException("اجازهٔ VPN داده نشده است")
            synchronized(gate) { tun = established }
            val core = controller ?: CoreBridge.open(callbacks()).also { controller = it }
            if (!startCore(core, config, established.fd, token, VpnConnectPolicy.TIMEOUT_MS)) {
                if (cancelConnect.get() || generation.get() != token) return
                throw IllegalStateException(VpnConnectPolicy.TIMEOUT_MESSAGE)
            }
            if (cancelConnect.get() || generation.get() != token) return
            val prefs = runCatching {
                kotlinx.coroutines.runBlocking { com.solanvpn.app.data.PrefsStore(this@SolanVpnService).flow.first() }
            }.getOrNull()
            currentSanctionedOnly = prefs?.sanctionedOnly == true && !prefs.routeDomains.isNullOrEmpty()
            finishConnected(token)
            if (mode == "proxy") {
                scheduleManualVerify(core, currentSanctionedOnly, token)
            }
        } catch (error: Throwable) {
            if (cancelConnect.get() || generation.get() != token) return
            val rawMsg = error.message.orEmpty()
            val isPermissionError = rawMsg.contains("اجازه")
            if (!isPermissionError && currentServerId > 0L) {
                ServerBlacklistStore.markBad(this, currentServerId)
            }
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
            if (isPermissionError || currentAutoSelect) {
                VpnFiles.clearDesired(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                lastNotifText = null
                stopSelf()
                return
            }
            // Stop before trying another server, otherwise a failover that keeps
            // "succeeding" (port open, config broken) loops forever.
            if (failures >= MAX_FAILURES || failoverHops >= MAX_FAILURES) {
                VpnFiles.clearDesired(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                lastNotifText = null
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

    private fun finishConnected(token: Int) {
        connectedAt = SystemClock.elapsedRealtime()
        if (!machine.markConnected()) return
        failures = 0
        failoverHops = 0
        failoverTried.clear()
        failoverCurrent = null
        watchdog.reset(connectedAt, 0L)
        watchdogBusy.set(false)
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
    }

    private fun connectAutoSelect(data: Bundle, token: Int) {
        val session = com.solanvpn.app.data.CacheStore(this).load()
        val prefs = kotlinx.coroutines.runBlocking { com.solanvpn.app.data.PrefsStore(this@SolanVpnService).flow.first() }
        val allServers = session?.servers.orEmpty()
        val pool = if (currentCountryFilter.isNotBlank()) {
            val wanted = com.solanvpn.app.util.normalizeCountryCode(currentCountryFilter)
            allServers.filter { com.solanvpn.app.util.normalizeCountryCode(it.countryCode) == wanted }
        } else {
            allServers
        }
        if (pool.isEmpty()) throw IllegalStateException("سروری برای اتصال نیست")

        val dns = data.getStringArrayList(EXTRA_DNS) ?: ArrayList(prefs.dnsServers.ifEmpty { listOf("1.1.1.1") })
        val excluded = data.getStringArrayList(EXTRA_EXCLUDED) ?: ArrayList(prefs.excluded.toList())
        val allowed = data.getStringArrayList(EXTRA_ALLOWED) ?: arrayListOf()
        val domains = if (prefs.sanctionedOnly) prefs.routeDomains else emptyList()
        val sanctionedOnly = domains.isNotEmpty()
        val allowLan = prefs.allowLan(LanAddress.hotspotUp())

        message = BestLocationPolicy.MSG_TESTING
        promote(message)
        push()

        val blacklisted = ServerBlacklistStore.activeIds(this)

        // Fast path: the last server that really passed data is tried first with one
        // real-delay probe (max ~2 s). If it answers, skip the TCP ping of every server
        // and the parallel probe, and connect to it directly.
        val lastGoodId = LastGoodServerStore.read(this)
        val lastGood = pool.firstOrNull { it.id == lastGoodId && it.id !in blacklisted }
        var lastGoodOk = false
        if (lastGood != null) {
            val delay = probeOne(lastGood, dns, prefs.fragment, FastProbePolicy.LAST_GOOD_TIMEOUT_MS, token)
            if (cancelConnect.get() || generation.get() != token) return
            lastGoodOk = delay > 0L
        }

        val tcpPings: Map<Long, Int>
        val probeCandidates: List<com.solanvpn.app.data.ServerNode>
        val realDelays: Map<Long, Long>
        if (lastGoodOk && lastGood != null) {
            tcpPings = emptyMap()
            probeCandidates = listOf(lastGood)
            realDelays = mapOf(lastGood.id to 1L)
        } else {
            tcpPings = tcpPingAll(pool, token)
            if (cancelConnect.get() || generation.get() != token) return
            val skip = if (lastGood != null) blacklisted + lastGood.id else blacklisted
            probeCandidates = BestLocationPolicy.selectProbeCandidates(pool, tcpPings, skip)
            realDelays = measureRealDelays(probeCandidates, dns, prefs.fragment, token)
            if (cancelConnect.get() || generation.get() != token) return
        }

        val ranked = BestLocationPolicy.rankCandidates(
            probeCandidates = probeCandidates,
            realDelays = realDelays,
            allServers = pool,
            tcpPings = tcpPings,
            blacklistedIds = blacklisted,
            maxAttempts = BestLocationPolicy.MAX_AUTO_ATTEMPTS,
        )
        // Keep the other probed servers as later fallbacks, and if the last-good server
        // failed its quick probe do not try it first again.
        val candidates = ArrayList<com.solanvpn.app.data.ServerNode>()
        if (lastGoodOk && lastGood != null) candidates.add(lastGood)
        for (node in ranked) {
            if (candidates.size >= BestLocationPolicy.MAX_AUTO_ATTEMPTS) break
            if (candidates.none { it.id == node.id } && !(lastGood != null && !lastGoodOk && node.id == lastGood.id)) {
                candidates.add(node)
            }
        }
        if (candidates.isEmpty()) throw IllegalStateException(BestLocationPolicy.MSG_ALL_FAILED)

        // Index loop so the list can be refreshed while falling back.
        var index = 0
        var alternativesRefreshed = false
        while (index < candidates.size) {
            val candidate = candidates[index]
            index += 1
            if (cancelConnect.get() || generation.get() != token) return
            val link = LinkParser.parse(candidate.configUri) ?: continue
            val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, allowLan, prefs.hotspotPort, LanAuth.forConfig(this, prefs.hotspotPort))
            title = candidate.name
            currentServerId = candidate.id
            message = if (index == 1) {
                "در حال اتصال به ${candidate.name}…"
            } else {
                "${BestLocationPolicy.MSG_NEXT_SERVER} (${candidate.name})"
            }
            promote(message)
            push()

            val established = openTun(dns, excluded, allowed) ?: throw IllegalStateException("اجازهٔ VPN داده نشده است")
            synchronized(gate) { tun = established }
            val core = controller ?: CoreBridge.open(callbacks()).also { controller = it }
            val started = try {
                startCore(core, config, established.fd, token, BestLocationPolicy.AUTO_CONNECT_TIMEOUT_MS)
            } catch (_: Throwable) {
                if (cancelConnect.get() || generation.get() != token) return
                ServerBlacklistStore.markBad(this, candidate.id)
                stopCore()
                closeTun()
                if (lastGoodOk && lastGood != null && candidate.id == lastGood.id && !alternativesRefreshed) {
                    alternativesRefreshed = true
                    refreshAutoAlternatives(candidates, index, pool, lastGood.id, dns, prefs.fragment, token)
                    if (cancelConnect.get() || generation.get() != token) return
                }
                continue
            }
            if (!started || cancelConnect.get() || generation.get() != token) {
                stopCore()
                closeTun()
                return
            }

            message = BestLocationPolicy.MSG_VERIFYING
            push()
            val dataOk = verifyTunnelData(core, sanctionedOnly, token)
            if (cancelConnect.get() || generation.get() != token) {
                stopCore()
                closeTun()
                return
            }
            if (!dataOk) {
                ServerBlacklistStore.markBad(this, candidate.id)
                stopCore()
                closeTun()
                message = BestLocationPolicy.MSG_NEXT_SERVER
                promote(message)
                push()
                // The remembered server was accepted on its quick probe alone, so the
                // remaining alternatives were never freshly measured. Measure them now.
                if (lastGoodOk && lastGood != null && candidate.id == lastGood.id && !alternativesRefreshed) {
                    alternativesRefreshed = true
                    refreshAutoAlternatives(candidates, index, pool, lastGood.id, dns, prefs.fragment, token)
                    if (cancelConnect.get() || generation.get() != token) return
                }
                continue
            }

            // Verified working tunnel!
            ServerBlacklistStore.markGood(this, candidate.id)
            LastGoodServerStore.write(this, candidate.id)
            currentSanctionedOnly = sanctionedOnly
            message = ""
            VpnFiles.writeDesired(
                this,
                config,
                "proxy",
                candidate.name,
                excluded,
                allowed,
                dns,
                serverId = candidate.id,
                autoSelect = true,
                countryFilter = currentCountryFilter,
            )
            finishConnected(token)
            return
        }
        throw IllegalStateException(BestLocationPolicy.MSG_ALL_FAILED)
    }

    private fun scheduleManualVerify(core: CoreController, sanctionedOnly: Boolean, token: Int) {
        val thread = Thread({
            try {
                Thread.sleep(1500L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (cancelConnect.get() || generation.get() != token) return@Thread
            val ok = verifyTunnelData(core, sanctionedOnly, token)
            if (cancelConnect.get() || generation.get() != token) return@Thread
            if (ok && mode == "proxy" && currentServerId > 0L) {
                // A manually chosen server that really passed data is also a good
                // first try for the next best-location connect.
                LastGoodServerStore.write(this, currentServerId)
            }
            if (!ok) {
                worker.post {
                    if (token == generation.get() && machine.phase == VpnPhase.Connected && sessionDown == 0L) {
                        message = BestLocationPolicy.MSG_MANUAL_NO_DATA
                        push()
                    }
                }
            }
        }, "solan-manual-verify")
        thread.isDaemon = true
        thread.start()
    }

    /**
     * Verifies real internet data flows through the active Xray tunnel.
     * Primary: core.measureDelay() (works even in sanctionedOnly mode).
     * Fallback: HTTP 204 GET through local Xray HTTP proxy (when not sanctionedOnly).
     */
    private fun verifyTunnelData(core: CoreController, sanctionedOnly: Boolean, token: Int): Boolean {
        if (cancelConnect.get() || generation.get() != token) return false
        val timeoutMs = BestLocationPolicy.TUNNEL_VERIFY_TIMEOUT_MS
        for (url in BestLocationPolicy.PROBE_URLS) {
            if (cancelConnect.get() || generation.get() != token) return false
            val delay = measureCoreDelayWithTimeout(core, url, timeoutMs, token)
            if (delay > 0L) return true
        }
        if (!sanctionedOnly && !cancelConnect.get() && generation.get() == token) {
            if (httpProxyVerify(XrayConfig.HTTP_PORT, "www.gstatic.com", "/generate_204", 2500)) return true
            if (httpProxyVerify(XrayConfig.HTTP_PORT, "cp.cloudflare.com", "/", 2500)) return true
        }
        return false
    }

    private fun measureCoreDelayWithTimeout(core: CoreController, url: String, timeoutMs: Long, token: Int): Long {
        val result = AtomicReference<Long>(-1L)
        val done = AtomicBoolean(false)
        val t = Thread({
            try {
                val ms = core.measureDelay(url)
                result.set(if (ms > 0L) ms else -1L)
            } catch (_: Throwable) {
                result.set(-1L)
            } finally {
                done.set(true)
            }
        }, "solan-core-delay")
        t.isDaemon = true
        t.start()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!done.get() && SystemClock.elapsedRealtime() < deadline) {
            if (cancelConnect.get() || generation.get() != token) return -1L
            try {
                Thread.sleep(40L)
            } catch (_: InterruptedException) {
                return -1L
            }
        }
        return if (done.get()) result.get() else -1L
    }

    private fun httpProxyVerify(port: Int, host: String, path: String, timeoutMs: Int): Boolean {
        return try {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs)
                socket.soTimeout = timeoutMs
                val req = "GET http://$host$path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(req.toByteArray())
                socket.getOutputStream().flush()
                val buf = ByteArray(256)
                val read = socket.getInputStream().read(buf)
                if (read <= 0) return false
                val head = String(buf, 0, read)
                head.contains(" 204") || head.contains(" 200")
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun tcpPingAll(servers: List<com.solanvpn.app.data.ServerNode>, token: Int): Map<Long, Int> {
        val results = java.util.concurrent.ConcurrentHashMap<Long, Int>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8.coerceAtMost(servers.size.coerceAtLeast(1)))
        try {
            val futures = servers.map { node ->
                pool.submit {
                    if (cancelConnect.get() || generation.get() != token) return@submit
                    val ms = tcpPing(node.host, if (node.port > 0) node.port else 443)
                    results[node.id] = if (ms in 0 until 9999) ms else -1
                }
            }
            val deadline = SystemClock.elapsedRealtime() + 3_500L
            for (f in futures) {
                if (cancelConnect.get() || generation.get() != token) break
                val left = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
                try {
                    f.get(left, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {
                    f.cancel(true)
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return results
    }

    /** Replaces the not-yet-tried auto-select candidates with a fresh TCP ping + parallel real-delay probe (early stop). */
    private fun refreshAutoAlternatives(
        candidates: ArrayList<com.solanvpn.app.data.ServerNode>,
        fromIndex: Int,
        pool: List<com.solanvpn.app.data.ServerNode>,
        failedId: Long,
        dns: List<String>,
        fragment: String,
        token: Int,
    ) {
        message = BestLocationPolicy.MSG_TESTING
        promote(message)
        push()
        val tcpPings = tcpPingAll(pool, token)
        if (cancelConnect.get() || generation.get() != token) return
        val blacklisted = ServerBlacklistStore.activeIds(this) + failedId
        val probeCandidates = BestLocationPolicy.selectProbeCandidates(pool, tcpPings, blacklisted, triedIds = setOf(failedId))
        val realDelays = measureRealDelays(probeCandidates, dns, fragment, token)
        if (cancelConnect.get() || generation.get() != token) return
        val ranked = BestLocationPolicy.rankCandidates(
            probeCandidates = probeCandidates,
            realDelays = realDelays,
            allServers = pool,
            tcpPings = tcpPings,
            blacklistedIds = blacklisted,
            maxAttempts = BestLocationPolicy.MAX_AUTO_ATTEMPTS,
        )
        while (candidates.size > fromIndex) candidates.removeAt(candidates.size - 1)
        for (node in ranked) {
            if (candidates.size >= BestLocationPolicy.MAX_AUTO_ATTEMPTS) break
            if (node.id != failedId && candidates.none { it.id == node.id }) candidates.add(node)
        }
    }

    private fun probeOne(
        node: com.solanvpn.app.data.ServerNode,
        dns: List<String>,
        fragment: String,
        timeoutMs: Long,
        token: Int,
    ): Long {
        val link = LinkParser.parse(node.configUri) ?: return -1L
        val probeConfig = runCatching { XrayConfig.probe(link, dns, fragment) }.getOrNull() ?: return -1L
        val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
        return try {
            val future = exec.submit<Long> { CoreBridge.measureOutboundDelay(probeConfig, BestLocationPolicy.PROBE_URLS.first()) }
            try {
                future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                future.cancel(true)
                -1L
            }
        } finally {
            exec.shutdownNow()
        }
    }

    /**
     * Probes candidates in parallel and stops early: as soon as one succeeds, it waits at
     * most ~1 s more for better results (or not at all if that first success is < 300 ms),
     * instead of waiting for every probe to finish or time out.
     */
    private fun measureRealDelays(
        candidates: List<com.solanvpn.app.data.ServerNode>,
        dns: List<String>,
        fragment: String,
        token: Int,
    ): Map<Long, Long> {
        if (candidates.isEmpty()) return emptyMap()
        val results = HashMap<Long, Long>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(candidates.size.coerceAtMost(6))
        val done = java.util.concurrent.ExecutorCompletionService<Pair<Long, Long>>(pool)
        try {
            var submitted = 0
            for (node in candidates) {
                val link = LinkParser.parse(node.configUri) ?: continue
                val probeConfig = runCatching { XrayConfig.probe(link, dns, fragment) }.getOrNull() ?: continue
                done.submit {
                    val ms = if (cancelConnect.get() || generation.get() != token) -1L
                    else CoreBridge.measureOutboundDelay(probeConfig, BestLocationPolicy.PROBE_URLS.first())
                    node.id to ms
                }
                submitted += 1
            }
            val startedAt = SystemClock.elapsedRealtime()
            var firstSuccessAt: Long? = null
            var best = Long.MAX_VALUE
            var received = 0
            while (received < submitted) {
                if (cancelConnect.get() || generation.get() != token) break
                val deadline = FastProbePolicy.deadline(startedAt, firstSuccessAt, best)
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0L) break
                val finished = done.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                received += 1
                val (id, ms) = try {
                    finished.get()
                } catch (_: Throwable) {
                    continue
                }
                results[id] = ms
                if (ms > 0L) {
                    if (firstSuccessAt == null) firstSuccessAt = SystemClock.elapsedRealtime()
                    if (ms < best) best = ms
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return results
    }

    private fun startCore(core: CoreController, config: String, fd: Int, token: Int, timeoutMs: Long = VpnConnectPolicy.TIMEOUT_MS): Boolean {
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
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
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
        // cancelNow() (user disconnect from the app, notification, widget or tile) runs on
        // the main thread and stops the core. If it lands while this poll is inside the
        // stats harvest or the 30 s usage flush above, the core is stopped on purpose.
        // Re-check before reporting "هستهٔ اتصال متوقف شد" for a manual disconnect.
        if (token != generation.get() || cancelConnect.get() || machine.phase != VpnPhase.Connected) return
        if (message == BestLocationPolicy.MSG_MANUAL_NO_DATA && sessionDown > 0L) {
            message = ""
        }
        if (controller?.isRunning == false) {
            val runtime = com.solanvpn.app.data.VpnRuntime.read(this)
            val saved = if (runtime.reconnectDrop) VpnFiles.desired(this) else null
            message = if (saved != null) "اتصال قطع شد، در حال اتصال دوباره…" else "هستهٔ اتصال متوقف شد"
            machine.fail()
            harvestStats()
            closeTun()
            push()
            val account = UsageFlush.flush(this)
            if (account.disconnect) {
                stopForAccount(account.message)
                return
            }
            if (saved != null) {
                if (currentServerId > 0L) ServerBlacklistStore.markBad(this, currentServerId)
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
                lastNotifText = null
                stopSelf()
            }
            return
        }
        maybePingAlert()
        maybeRunWatchdog(token)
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
            serverId = currentServerId,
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
            putLong("serverId", status.serverId)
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
            raw.contains("دیتا") || raw.contains("سروری") || raw.contains("پاسخ نداد") -> raw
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

    private fun maybeRunWatchdog(token: Int) {
        if (!currentAutoSelect || mode != "proxy") return
        val core = controller ?: return
        val now = SystemClock.elapsedRealtime()
        if (!watchdog.shouldProbe(now, sessionDown, currentAutoSelect, message == "شبکه قطع شد")) return
        if (!watchdogBusy.compareAndSet(false, true)) return
        val sanctioned = currentSanctionedOnly
        val t = Thread({
            val ok = try {
                verifyTunnelData(core, sanctioned, token)
            } catch (_: Throwable) {
                false
            }
            worker.post {
                watchdogBusy.set(false)
                if (token != generation.get() || cancelConnect.get() || machine.phase != VpnPhase.Connected) return@post
                if (watchdog.recordProbeResult(ok, SystemClock.elapsedRealtime())) {
                    if (currentServerId > 0L) ServerBlacklistStore.markBad(this@SolanVpnService, currentServerId)
                    message = BestLocationPolicy.MSG_NEXT_SERVER
                    push()
                    val saved = VpnFiles.desired(this@SolanVpnService) ?: return@post
                    val nextBundle = bundleOf(saved).apply {
                        putBoolean(EXTRA_REPLACE, true)
                        putBoolean(EXTRA_AUTO_SELECT, true)
                    }
                    connect(nextBundle)
                }
            }
        }, "solan-watchdog")
        t.isDaemon = true
        t.start()
    }

    private fun tryFailover(): Boolean {
        return try {
            val session = com.solanvpn.app.data.CacheStore(this).load() ?: return false
            val prefs = kotlinx.coroutines.runBlocking { com.solanvpn.app.data.PrefsStore(this@SolanVpnService).flow.first() }
            // Current server: the one this failover chain last switched to (kept in memory,
            // because the :vpn process must not write the single-process DataStore),
            // otherwise the server the UI selected.
            val current = failoverCurrent ?: currentServerId.takeIf { it > 0L } ?: prefs.selectedServer
            failoverTried.add(current)
            val token = generation.get()
            val blacklisted = ServerBlacklistStore.activeIds(this)
            val pool = session.servers.filter { it.id != current && it.id !in failoverTried }
            if (pool.isEmpty()) return false
            val tcpPings = tcpPingAll(pool, token)
            val probeCandidates = BestLocationPolicy.selectProbeCandidates(pool, tcpPings, blacklisted, failoverTried)
            val dns = prefs.dnsServers
            val realDelays = measureRealDelays(probeCandidates, dns, prefs.fragment, token)
            val ranked = BestLocationPolicy.rankCandidates(
                probeCandidates = probeCandidates,
                realDelays = realDelays,
                allServers = pool,
                tcpPings = tcpPings,
                blacklistedIds = blacklisted,
                triedIds = failoverTried,
                maxAttempts = 1,
            ).firstOrNull() ?: return false
            val link = LinkParser.parse(ranked.configUri) ?: return false
            val domains = if (prefs.sanctionedOnly) prefs.routeDomains else emptyList()
            val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, prefs.allowLan(LanAddress.hotspotUp()), prefs.hotspotPort, LanAuth.forConfig(this, prefs.hotspotPort))
            // Keep the user's "only these apps" list across a server switch.
            val allowed = savedAllowedApps(VpnFiles.desired(this))
            VpnFiles.writeDesired(this, config, "proxy", ranked.name, prefs.excluded.toList(), allowed, dns, ranked.id, currentAutoSelect, currentCountryFilter)
            failoverCurrent = ranked.id
            failoverTried.add(ranked.id)
            failoverHops += 1
            title = ranked.name
            message = "${BestLocationPolicy.MSG_NEXT_SERVER} (${ranked.name})"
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

    /** Returns true when the service is in the foreground. */
    private fun promote(text: String): Boolean {
        try {
            val notification = notification(text)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            lastNotifText = text
            return true
        } catch (_: Throwable) {
            message = "اتصال برقرار نشد: سرویس اتصال شروع نشد"
            machine.fail()
            push()
            stopSelf()
            return false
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
            putLong(EXTRA_SERVER_ID, json.optLong("serverId"))
            putBoolean(EXTRA_AUTO_SELECT, json.optBoolean("autoSelect"))
            putString(EXTRA_COUNTRY_FILTER, json.optString("countryFilter"))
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
        const val EXTRA_SERVER_ID = "serverId"
        const val EXTRA_AUTO_SELECT = "autoSelect"
        const val EXTRA_COUNTRY_FILTER = "countryFilter"
        private const val CHANNEL = "solan_vpn"
        private const val NOTIF_ID = 41
        private const val MAX_FAILURES = 3
    }
}
