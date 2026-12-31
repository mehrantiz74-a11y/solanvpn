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
    private val bgOptimizeBusy = AtomicBoolean(false)
    @Volatile private var hasUpgradedThisSession = false
    @Volatile private var currentServerRealDelayMs = -1L
    private var activeConfigJson = ""
    private var activeDns: List<String> = listOf("1.1.1.1")
    private var activeExcluded: List<String> = emptyList()
    private var activeAllowed: List<String> = emptyList()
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
    @Volatile private var isForeground = false
    @Volatile private var currentAttemptId = 0L
    @Volatile private var latestStartId = -1

    private fun logDiag(
        stage: String,
        phase: String = machine.phase.name,
        error: Throwable? = null,
        detail: String = "",
    ) {
        val elapsed = if (connectStartedAt > 0L) (SystemClock.elapsedRealtime() - connectStartedAt).coerceAtLeast(0L) else -1L
        com.solanvpn.app.data.DiagnosticStore.append(
            this,
            com.solanvpn.app.data.ErrorReportPolicy.formatConnectEvent(
                stage = stage,
                phase = phase,
                attemptId = currentAttemptId,
                elapsedMs = elapsed,
                error = error,
                detail = detail,
            ),
        )
    }

    private fun updateProgressNotification(text: String) {
        if (isForeground) {
            updateNotification(text)
        } else {
            promote(text)
        }
    }

    private fun openTunOrThrow(
        dns: List<String>,
        excluded: List<String>,
        allowed: List<String>,
        stage: String,
    ): ParcelFileDescriptor {
        val established = openTun(dns, excluded, allowed)
        if (established != null) return established
        val missingConsent = runCatching { prepare(this) != null }.getOrDefault(false)
        val reason = if (missingConsent) "vpn_consent_missing" else "tun_establish_null"
        logDiag(stage = stage, phase = "Error", detail = "reason=$reason")
        val msg = if (missingConsent) {
            "اجازهٔ VPN داده نشده است"
        } else {
            "ساخت تونل VPN ممکن نشد (ممکن است فیلترشکن دیگری فعال باشد)"
        }
        throw IllegalStateException(msg)
    }

    private lateinit var incoming: Messenger

    private fun bindMessenger() {
        incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
            // Copy before the Handler recycles the Message. Reading replyTo or data
            // later on the worker thread drops the UI client and leaves the screen on قطع است.
            val what = msg.what
            val reply = msg.replyTo
            val data = msg.data?.let { Bundle(it) } ?: Bundle()
            val cmdAttemptId = data.getLong(EXTRA_ATTEMPT_ID, 0L)
            if (what == DISCONNECT) {
                if (cmdAttemptId == 0L || cmdAttemptId >= currentAttemptId) {
                    if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
                    cancelNow()
                }
            }
            worker.post {
                when (what) {
                    REGISTER, QUERY -> {
                        if (reply != null) client = reply
                        push()
                    }
                    CONNECT -> {
                        if (cmdAttemptId > 0L && currentAttemptId > 0L && cmdAttemptId < currentAttemptId) {
                            logDiag("msg_connect_stale_ignored", detail = "cmd=$cmdAttemptId")
                        } else {
                            if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
                            connect(data)
                        }
                    }
                    DISCONNECT -> {
                        if (cmdAttemptId > 0L && currentAttemptId > 0L && cmdAttemptId < currentAttemptId) {
                            logDiag("msg_disconnect_stale_ignored", detail = "cmd=$cmdAttemptId")
                        } else {
                            if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
                            disconnect(user = true, stopAttemptId = cmdAttemptId)
                        }
                    }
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
        latestStartId = startId
        val cmdAttemptId = intent?.getLongExtra(EXTRA_ATTEMPT_ID, 0L) ?: 0L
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
            if (cmdAttemptId == 0L || cmdAttemptId >= currentAttemptId) {
                if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
                cancelNow()
                worker.post { disconnect(user = true, stopAttemptId = cmdAttemptId, stopStartId = startId) }
            }
            return START_NOT_STICKY
        }
        if (!promoted) return START_NOT_STICKY
        if (stopping) {
            if (cmdAttemptId > 0L && currentAttemptId > 0L && cmdAttemptId < currentAttemptId) {
                logDiag("start_cmd_stop_stale_ignored", detail = "cmd=$cmdAttemptId startId=$startId")
                return START_NOT_STICKY
            }
            if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
            cancelNow()
            worker.post { disconnect(user = true, stopAttemptId = cmdAttemptId, stopStartId = startId) }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH) {
            if (!active) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                isForeground = false
                lastNotifText = null
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        if (cmdAttemptId > 0L && currentAttemptId > 0L && cmdAttemptId < currentAttemptId) {
            logDiag("start_cmd_connect_stale_ignored", detail = "cmd=$cmdAttemptId startId=$startId")
            return START_NOT_STICKY
        }
        if (cmdAttemptId > 0L) currentAttemptId = cmdAttemptId
        worker.post {
            val saved = VpnFiles.desired(this)
            if (saved == null) return@post
            val savedAttempt = saved.optLong("attemptId", 0L)
            if (savedAttempt > 0L && currentAttemptId > 0L && savedAttempt < currentAttemptId) {
                logDiag("saved_desired_stale_ignored", detail = "saved=$savedAttempt")
                return@post
            }
            if (savedAttempt > 0L && savedAttempt > currentAttemptId) currentAttemptId = savedAttempt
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
                updateProgressNotification(if (current == VpnPhase.Connected) statusText() else "در حال اتصال")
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
        hasUpgradedThisSession = false
        currentServerRealDelayMs = -1L
        bgOptimizeBusy.set(false)
        val bundleAttempt = data.getLong(EXTRA_ATTEMPT_ID, 0L)
        if (bundleAttempt > 0L && bundleAttempt > currentAttemptId) currentAttemptId = bundleAttempt
        updateProgressNotification("در حال اتصال")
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
            activeConfigJson = config
            activeDns = dns
            activeExcluded = excluded
            activeAllowed = allowed
            val established = openTunOrThrow(dns, excluded, allowed, stage = "open_tun_manual")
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
            logDiag(stage = "connect_failed", phase = "Error", error = error, detail = "serverId=$currentServerId auto=$currentAutoSelect")
            machine.fail()
            updateProgressNotification(message)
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
                isForeground = false
                lastNotifText = null
                if (latestStartId > 0) stopSelfResult(latestStartId) else stopSelf()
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
        hasUpgradedThisSession = false
        currentServerRealDelayMs = -1L
        bgOptimizeBusy.set(false)
        watchdog.reset(connectedAt, 0L)
        watchdogBusy.set(false)
        registerNet()
        val account = UsageFlush.flush(this)
        if (account.disconnect) {
            stopForAccount(account.message)
            return
        }
        com.solanvpn.app.data.VpnRuntime.patch(this) { it.copy(lastConnected = true) }
        updateProgressNotification(statusText())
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
        activeDns = dns
        activeExcluded = excluded
        activeAllowed = allowed

        val nowMs = System.currentTimeMillis()
        val netKey = NetworkFingerprint.current(this)
        val cache = ServerProbeCacheStore.load(this, nowMs)
        val blacklisted = ServerBlacklistStore.activeIds(this, nowMs)

        // 1) WARM CACHE FAST PATH: reconnect within 30 min on the same network connects IMMEDIATELY
        //    to the cached good server without blocking on probes or synchronous data checks.
        val warmWinner = FastConnectPolicy.pickWarmCachedWinner(pool, cache, netKey, blacklisted, nowMs)
        if (warmWinner != null) {
            val (node, cachedDelay) = warmWinner
            val link = LinkParser.parse(node.configUri)
            if (link != null) {
                val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, allowLan, prefs.hotspotPort, LanAuth.forConfig(this, prefs.hotspotPort))
                title = node.name
                currentServerId = node.id
                currentServerRealDelayMs = cachedDelay
                activeConfigJson = config
                message = "در حال اتصال به ${node.name}…"
                updateProgressNotification(message)
                push()
                val established = openTunOrThrow(dns, excluded, allowed, stage = "open_tun_warm_cache")
                synchronized(gate) { tun = established }
                val core = controller ?: CoreBridge.open(callbacks()).also { controller = it }
                val started = try {
                    startCore(core, config, established.fd, token, BestLocationPolicy.AUTO_CONNECT_TIMEOUT_MS)
                } catch (_: Throwable) {
                    false
                }
                if (cancelConnect.get() || generation.get() != token) {
                    stopCore()
                    closeTun()
                    return
                }
                if (started) {
                    currentSanctionedOnly = sanctionedOnly
                    message = ""
                    VpnFiles.writeDesired(
                        this,
                        config,
                        "proxy",
                        node.name,
                        excluded,
                        allowed,
                        dns,
                        serverId = node.id,
                        autoSelect = true,
                        countryFilter = currentCountryFilter,
                    )
                    finishConnected(token)
                    val needsBg = !cache.hasRecentBgScan(netKey, nowMs) && pool.size > 1
                    scheduleAutoPostConnectVerifyAndOptimize(
                        core = core,
                        connectedNode = node,
                        pool = pool,
                        netKey = netKey,
                        dns = dns,
                        domains = domains,
                        fragment = prefs.fragment,
                        blockAds = prefs.blockAds,
                        allowLan = allowLan,
                        hotspotPort = prefs.hotspotPort,
                        sanctionedOnly = sanctionedOnly,
                        token = token,
                        runBgOptimize = needsBg,
                    )
                    return
                } else {
                    ServerBlacklistStore.markBad(this, node.id)
                    ServerProbeCacheStore.update(this) { it.invalidateServer(netKey, node.id, System.currentTimeMillis()) }
                    stopCore()
                    closeTun()
                }
            }
        }

        // 2) COLD CACHE FAST PATH: direct high-concurrency parallel Xray probes ordered by
        //    worked protocols + nearby countries + protocol diversity. Returns on the VERY FIRST
        //    server that passes real data!
        message = BestLocationPolicy.MSG_TESTING
        updateProgressNotification(message)
        push()

        val freshBlacklisted = ServerBlacklistStore.activeIds(this)
        val wave1 = FastConnectPolicy.selectProbeWave(
            servers = pool,
            cache = cache,
            networkKey = netKey,
            blacklistedIds = freshBlacklisted,
            nowMs = System.currentTimeMillis(),
            waveSize = FastConnectPolicy.FIRST_WAVE_SIZE,
        )
        val wave1Result = probeWaveFirstWinner(wave1, dns, prefs.fragment, netKey, token)
        if (cancelConnect.get() || generation.get() != token) return

        val candidates = ArrayList<Pair<com.solanvpn.app.data.ServerNode, Long>>()
        val seenIds = HashSet<Long>()
        for (pair in wave1Result.winners) {
            if (seenIds.add(pair.first.id)) candidates.add(pair)
        }

        // If Wave 1 found zero data-passing servers, do a fast 48-thread TCP sweep (<= 1.5s)
        // on the remaining servers and probe Wave 2 of 16 TCP-responsive hosts in parallel.
        if (candidates.isEmpty()) {
            val triedWave1 = wave1.map { it.id }.toSet()
            val remaining = pool.filter { it.id !in triedWave1 && it.id !in freshBlacklisted }
            if (remaining.isNotEmpty()) {
                val tcpPings = tcpPingAll(remaining, token)
                if (cancelConnect.get() || generation.get() != token) return
                ServerProbeCacheStore.update(this) { it.recordTcpPings(netKey, tcpPings, System.currentTimeMillis()) }
                val updatedCache = ServerProbeCacheStore.load(this)
                val wave2 = FastConnectPolicy.selectProbeWave(
                    servers = pool,
                    cache = updatedCache,
                    networkKey = netKey,
                    blacklistedIds = freshBlacklisted,
                    triedIds = triedWave1,
                    nowMs = System.currentTimeMillis(),
                    extraTcpPings = tcpPings,
                    waveSize = FastConnectPolicy.SECOND_WAVE_SIZE,
                )
                val wave2Result = probeWaveFirstWinner(wave2, dns, prefs.fragment, netKey, token)
                if (cancelConnect.get() || generation.get() != token) return
                for (pair in wave2Result.winners) {
                    if (seenIds.add(pair.first.id)) candidates.add(pair)
                }
                // Fallback if measureOutboundDelay failed everywhere on this device/network
                if (candidates.isEmpty()) {
                    val tcpFallback = remaining
                        .filter { (tcpPings[it.id] ?: -1) >= 0 }
                        .sortedBy { tcpPings[it.id] ?: Int.MAX_VALUE }
                        .take(BestLocationPolicy.MAX_AUTO_ATTEMPTS)
                    for (node in tcpFallback) {
                        if (seenIds.add(node.id)) candidates.add(node to -1L)
                    }
                }
            }
        }

        // Last resort fallback: try wave1 nodes directly via tunnel connect + verify
        if (candidates.isEmpty()) {
            for (node in wave1.take(BestLocationPolicy.MAX_AUTO_ATTEMPTS)) {
                if (seenIds.add(node.id)) candidates.add(node to -1L)
            }
        }
        if (candidates.isEmpty()) throw IllegalStateException(BestLocationPolicy.MSG_ALL_FAILED)

        var attempt = 0
        for ((candidate, probeDelay) in candidates.take(BestLocationPolicy.MAX_AUTO_ATTEMPTS)) {
            attempt += 1
            if (cancelConnect.get() || generation.get() != token) return
            val link = LinkParser.parse(candidate.configUri) ?: continue
            val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, allowLan, prefs.hotspotPort, LanAuth.forConfig(this, prefs.hotspotPort))
            title = candidate.name
            currentServerId = candidate.id
            currentServerRealDelayMs = probeDelay
            activeConfigJson = config
            message = if (attempt == 1) {
                "در حال اتصال به ${candidate.name}…"
            } else {
                "${BestLocationPolicy.MSG_NEXT_SERVER} (${candidate.name})"
            }
            updateProgressNotification(message)
            push()

            val established = openTunOrThrow(dns, excluded, allowed, stage = "open_tun_auto")
            synchronized(gate) { tun = established }
            val core = controller ?: CoreBridge.open(callbacks()).also { controller = it }
            val started = try {
                startCore(core, config, established.fd, token, BestLocationPolicy.AUTO_CONNECT_TIMEOUT_MS)
            } catch (_: Throwable) {
                if (cancelConnect.get() || generation.get() != token) return
                ServerBlacklistStore.markBad(this, candidate.id)
                stopCore()
                closeTun()
                continue
            }
            if (!started || cancelConnect.get() || generation.get() != token) {
                stopCore()
                closeTun()
                return
            }

            // If this candidate was NOT pre-verified by measureOutboundDelay, verify synchronously now.
            if (probeDelay <= 0L) {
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
                    updateProgressNotification(message)
                    push()
                    continue
                }
            }

            // Connected to a working server! Mark Connected IMMEDIATELY and optimize in background.
            val sig = ProtocolSignature.of(candidate)
            ServerBlacklistStore.markGood(this, candidate.id)
            LastGoodServerStore.write(this, candidate.id)
            ServerProbeCacheStore.update(this) {
                it.recordLastGood(netKey, candidate.id, sig, probeDelay, System.currentTimeMillis())
            }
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
            scheduleAutoPostConnectVerifyAndOptimize(
                core = core,
                connectedNode = candidate,
                pool = pool,
                netKey = netKey,
                dns = dns,
                domains = domains,
                fragment = prefs.fragment,
                blockAds = prefs.blockAds,
                allowLan = allowLan,
                hotspotPort = prefs.hotspotPort,
                sanctionedOnly = sanctionedOnly,
                token = token,
                runBgOptimize = pool.size > 1,
            )
            return
        }
        throw IllegalStateException(BestLocationPolicy.MSG_ALL_FAILED)
    }

    private fun scheduleAutoPostConnectVerifyAndOptimize(
        core: CoreController,
        connectedNode: com.solanvpn.app.data.ServerNode,
        pool: List<com.solanvpn.app.data.ServerNode>,
        netKey: String,
        dns: List<String>,
        domains: List<String>,
        fragment: String,
        blockAds: Boolean,
        allowLan: Boolean,
        hotspotPort: Int,
        sanctionedOnly: Boolean,
        token: Int,
        runBgOptimize: Boolean,
    ) {
        val t = Thread({
            try {
                Thread.sleep(900L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (cancelConnect.get() || generation.get() != token) return@Thread
            val verifyDelay = verifyTunnelDataDelay(core, sanctionedOnly, token)
            if (cancelConnect.get() || generation.get() != token) return@Thread
            if (verifyDelay <= 0L) {
                // Server stopped passing data right after connect: blacklist and switch cleanly.
                ServerBlacklistStore.markBad(this, connectedNode.id)
                ServerProbeCacheStore.update(this) {
                    it.invalidateServer(netKey, connectedNode.id, System.currentTimeMillis())
                }
                worker.post {
                    if (token != generation.get() || cancelConnect.get() || machine.phase != VpnPhase.Connected) return@post
                    if (sessionDown > 0L) return@post
                    message = BestLocationPolicy.MSG_NEXT_SERVER
                    push()
                    val saved = VpnFiles.desired(this@SolanVpnService) ?: return@post
                    val nextBundle = bundleOf(saved).apply {
                        putBoolean(EXTRA_REPLACE, true)
                        putBoolean(EXTRA_AUTO_SELECT, true)
                    }
                    connect(nextBundle)
                }
                return@Thread
            }

            // Data flows cleanly! Update cache with live delay.
            val sig = ProtocolSignature.of(connectedNode)
            val measured = if (verifyDelay > 1L) verifyDelay else currentServerRealDelayMs.takeIf { it > 0L } ?: 200L
            currentServerRealDelayMs = measured
            LastGoodServerStore.write(this, connectedNode.id)
            ServerProbeCacheStore.update(this) {
                it.recordLastGood(netKey, connectedNode.id, sig, measured, System.currentTimeMillis())
            }

            if (runBgOptimize && !hasUpgradedThisSession && bgOptimizeBusy.compareAndSet(false, true)) {
                try {
                    runBackgroundOptimize(
                        connectedNode = connectedNode,
                        currentDelayMs = measured,
                        pool = pool,
                        netKey = netKey,
                        dns = dns,
                        domains = domains,
                        fragment = fragment,
                        blockAds = blockAds,
                        allowLan = allowLan,
                        hotspotPort = hotspotPort,
                        token = token,
                    )
                } finally {
                    bgOptimizeBusy.set(false)
                }
            }
        }, "solan-auto-optimize")
        t.isDaemon = true
        t.start()
    }

    private fun runBackgroundOptimize(
        connectedNode: com.solanvpn.app.data.ServerNode,
        currentDelayMs: Long,
        pool: List<com.solanvpn.app.data.ServerNode>,
        netKey: String,
        dns: List<String>,
        domains: List<String>,
        fragment: String,
        blockAds: Boolean,
        allowLan: Boolean,
        hotspotPort: Int,
        token: Int,
    ) {
        try {
            Thread.sleep(FastConnectPolicy.BG_SCAN_START_DELAY_MS)
        } catch (_: InterruptedException) {
            return
        }
        if (cancelConnect.get() || generation.get() != token || hasUpgradedThisSession) return

        val nowMs = System.currentTimeMillis()
        val cache = ServerProbeCacheStore.load(this, nowMs)
        val blacklisted = ServerBlacklistStore.activeIds(this, nowMs)
        val bgCandidates = FastConnectPolicy.selectBgCandidates(
            servers = pool,
            cache = cache,
            networkKey = netKey,
            blacklistedIds = blacklisted,
            excludeIds = setOf(connectedNode.id),
            nowMs = nowMs,
            limit = FastConnectPolicy.BG_SCAN_BATCH_SIZE,
        )
        if (bgCandidates.isEmpty()) {
            ServerProbeCacheStore.update(this) { it.markBgScanDone(netKey, System.currentTimeMillis()) }
            return
        }

        val exec = java.util.concurrent.Executors.newFixedThreadPool(
            FastConnectPolicy.BG_SCAN_CONCURRENCY.coerceAtMost(bgCandidates.size.coerceAtLeast(1)),
        )
        val done = java.util.concurrent.ExecutorCompletionService<Pair<com.solanvpn.app.data.ServerNode, Long>>(exec)
        val measured = ArrayList<Pair<com.solanvpn.app.data.ServerNode, Long>>()
        try {
            var submitted = 0
            for (node in bgCandidates) {
                val link = LinkParser.parse(node.configUri) ?: continue
                val probeConfig = runCatching { XrayConfig.probe(link, dns, fragment) }.getOrNull() ?: continue
                done.submit {
                    val ms = if (cancelConnect.get() || generation.get() != token) -1L
                    else CoreBridge.measureOutboundDelay(probeConfig, BestLocationPolicy.PROBE_URLS.first())
                    node to ms
                }
                submitted += 1
            }
            val deadline = SystemClock.elapsedRealtime() + FastConnectPolicy.BG_SCAN_TIMEOUT_MS
            var received = 0
            while (received < submitted) {
                if (cancelConnect.get() || generation.get() != token) break
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0L) break
                val fut = done.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                received += 1
                val pair = try {
                    fut.get()
                } catch (_: Throwable) {
                    continue
                }
                measured.add(pair)
            }
        } finally {
            exec.shutdownNow()
        }

        if (cancelConnect.get() || generation.get() != token) return

        // Persist all discovered latencies & protocol stats for the next 30 minutes!
        val recordTime = System.currentTimeMillis()
        ServerProbeCacheStore.update(this, recordTime) { c ->
            for ((node, ms) in measured) {
                c.recordRealResult(netKey, node.id, ProtocolSignature.of(node), ms, recordTime)
            }
            c.markBgScanDone(netKey, recordTime)
        }

        // Check if we found a significantly faster server (combining fresh cache + this batch).
        val updatedCache = ServerProbeCacheStore.load(this, recordTime)
        val freshDelays = updatedCache.freshRealDelays(netKey, recordTime)
        val bestCandidate = pool
            .asSequence()
            .filter { it.id != connectedNode.id && it.id !in blacklisted }
            .mapNotNull { n -> freshDelays[n.id]?.takeIf { it > 0L }?.let { n to it } }
            .minByOrNull { it.second }

        if (bestCandidate != null && FastConnectPolicy.shouldUpgrade(
                currentServerId = connectedNode.id,
                currentDelayMs = currentDelayMs,
                candidateServerId = bestCandidate.first.id,
                candidateDelayMs = bestCandidate.second,
            )
        ) {
            worker.post {
                seamlessUpgradeTo(
                    candidate = bestCandidate.first,
                    candidateDelayMs = bestCandidate.second,
                    netKey = netKey,
                    dns = dns,
                    domains = domains,
                    fragment = fragment,
                    blockAds = blockAds,
                    allowLan = allowLan,
                    hotspotPort = hotspotPort,
                    token = token,
                )
            }
        } else {
            // Stay on current server and never switch again unless watchdog detects failure.
            worker.post {
                if (token == generation.get()) hasUpgradedThisSession = true
            }
        }
    }

    /**
     * Performs a ONE-TIME seamless server upgrade while staying in [VpnPhase.Connected].
     * Uses an atomic Android VpnService TUN handoff (new TUN established before closing old TUN)
     * so there is no unencrypted leak and no UI disconnect flicker.
     */
    private fun seamlessUpgradeTo(
        candidate: com.solanvpn.app.data.ServerNode,
        candidateDelayMs: Long,
        netKey: String,
        dns: List<String>,
        domains: List<String>,
        fragment: String,
        blockAds: Boolean,
        allowLan: Boolean,
        hotspotPort: Int,
        token: Int,
    ) {
        if (token != generation.get() || cancelConnect.get() || machine.phase != VpnPhase.Connected) return
        if (hasUpgradedThisSession || !currentAutoSelect || candidate.id == currentServerId) return
        val link = LinkParser.parse(candidate.configUri) ?: return
        val newConfig = runCatching {
            XrayConfig.proxy(link, dns, domains, fragment, blockAds, allowLan, hotspotPort, LanAuth.forConfig(this, hotspotPort))
        }.getOrNull() ?: return

        hasUpgradedThisSession = true
        val prevConfig = activeConfigJson
        val core = controller ?: return

        harvestStats()
        stopCore()

        val nextTun = openTun(activeDns, activeExcluded, activeAllowed)
        if (nextTun == null || cancelConnect.get() || generation.get() != token) {
            runCatching { nextTun?.close() }
            return
        }
        val oldTun = synchronized(gate) {
            val prev = tun
            tun = nextTun
            prev
        }
        runCatching { oldTun?.close() }

        val started = try {
            startCore(core, newConfig, nextTun.fd, token, 6_000L)
        } catch (_: Throwable) {
            false
        }
        if (cancelConnect.get() || generation.get() != token) {
            stopCore()
            closeTun()
            return
        }
        if (!started) {
            // Roll back cleanly to the previous working server so the user stays connected.
            ServerBlacklistStore.markBad(this, candidate.id)
            ServerProbeCacheStore.update(this) { it.invalidateServer(netKey, candidate.id, System.currentTimeMillis()) }
            if (prevConfig.isNotBlank()) {
                stopCore()
                val rollbackTun = openTun(activeDns, activeExcluded, activeAllowed)
                if (rollbackTun != null) {
                    val badTun = synchronized(gate) {
                        val prev = tun
                        tun = rollbackTun
                        prev
                    }
                    runCatching { badTun?.close() }
                    runCatching { startCore(core, prevConfig, rollbackTun.fd, token, 6_000L) }
                }
            }
            return
        }

        // Upgrade succeeded! Update state silently while staying Connected.
        currentServerId = candidate.id
        title = candidate.name
        currentServerRealDelayMs = candidateDelayMs
        activeConfigJson = newConfig
        message = ""
        ServerBlacklistStore.markGood(this, candidate.id)
        LastGoodServerStore.write(this, candidate.id)
        ServerProbeCacheStore.update(this) {
            it.recordLastGood(netKey, candidate.id, ProtocolSignature.of(candidate), candidateDelayMs, System.currentTimeMillis())
        }
        VpnFiles.writeDesired(
            this,
            newConfig,
            "proxy",
            candidate.name,
            activeExcluded,
            activeAllowed,
            activeDns,
            serverId = candidate.id,
            autoSelect = true,
            countryFilter = currentCountryFilter,
        )
        watchdog.reset(SystemClock.elapsedRealtime(), sessionDown)
        updateNotification(statusText())
        push()
    }

    private data class WaveProbeResult(
        val winners: List<Pair<com.solanvpn.app.data.ServerNode, Long>>,
    )

    /**
     * High-concurrency parallel real-delay probe (16 threads).
     * Returns IMMEDIATELY as soon as the first server proves real data flow (> 0 ms),
     * while caching all results that finished so far.
     */
    private fun probeWaveFirstWinner(
        candidates: List<com.solanvpn.app.data.ServerNode>,
        dns: List<String>,
        fragment: String,
        netKey: String,
        token: Int,
    ): WaveProbeResult {
        if (candidates.isEmpty()) return WaveProbeResult(emptyList())
        val winners = ArrayList<Pair<com.solanvpn.app.data.ServerNode, Long>>()
        val allFinished = ArrayList<Pair<com.solanvpn.app.data.ServerNode, Long>>()
        val exec = java.util.concurrent.Executors.newFixedThreadPool(
            candidates.size.coerceAtMost(FastConnectPolicy.FIRST_WAVE_SIZE),
        )
        val done = java.util.concurrent.ExecutorCompletionService<Pair<com.solanvpn.app.data.ServerNode, Long>>(exec)
        try {
            var submitted = 0
            for (node in candidates) {
                val link = LinkParser.parse(node.configUri) ?: continue
                val probeConfig = runCatching { XrayConfig.probe(link, dns, fragment) }.getOrNull() ?: continue
                done.submit {
                    val ms = if (cancelConnect.get() || generation.get() != token) -1L
                    else CoreBridge.measureOutboundDelay(probeConfig, BestLocationPolicy.PROBE_URLS.first())
                    node to ms
                }
                submitted += 1
            }
            val deadline = SystemClock.elapsedRealtime() + FastConnectPolicy.FIRST_WAVE_TIMEOUT_MS
            var settleDeadline = 0L
            var received = 0
            while (received < submitted) {
                if (cancelConnect.get() || generation.get() != token) break
                val nowEl = SystemClock.elapsedRealtime()
                val effectiveDeadline = if (settleDeadline > 0L) minOf(deadline, settleDeadline) else deadline
                val left = effectiveDeadline - nowEl
                if (left <= 0L) break
                val fut = done.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                received += 1
                val pair = try {
                    fut.get()
                } catch (_: Throwable) {
                    continue
                }
                allFinished.add(pair)
                if (pair.second > 0L) {
                    winners.add(pair)
                    if (settleDeadline == 0L) {
                        // Wait a short settle window so a lower-ping server in the same wave can finish.
                        settleDeadline = SystemClock.elapsedRealtime() + FastConnectPolicy.WAVE_SETTLE_WINDOW_MS
                    }
                }
            }
        } finally {
            exec.shutdownNow()
        }
        if (allFinished.isNotEmpty()) {
            val nowMs = System.currentTimeMillis()
            ServerProbeCacheStore.update(this, nowMs) { c ->
                for ((node, ms) in allFinished) {
                    c.recordRealResult(netKey, node.id, ProtocolSignature.of(node), ms, nowMs)
                }
            }
        }
        return WaveProbeResult(FastConnectPolicy.rankWaveWinners(winners))
    }

    private fun scheduleManualVerify(core: CoreController, sanctionedOnly: Boolean, token: Int) {
        val thread = Thread({
            try {
                Thread.sleep(1200L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (cancelConnect.get() || generation.get() != token) return@Thread
            val delay = verifyTunnelDataDelay(core, sanctionedOnly, token)
            if (cancelConnect.get() || generation.get() != token) return@Thread
            val ok = delay > 0L
            if (ok && mode == "proxy" && currentServerId > 0L) {
                LastGoodServerStore.write(this, currentServerId)
                val netKey = NetworkFingerprint.current(this)
                val node = com.solanvpn.app.data.CacheStore(this).load()?.servers?.firstOrNull { it.id == currentServerId }
                val sig = if (node != null) ProtocolSignature.of(node) else ""
                ServerProbeCacheStore.update(this) {
                    it.recordLastGood(netKey, currentServerId, sig, if (delay > 1L) delay else 150L, System.currentTimeMillis())
                }
            }
            if (!ok) {
                worker.post {
                    if (token != generation.get() || machine.phase != VpnPhase.Connected || sessionDown > 0L) return@post
                    // If the user picked a country (instant manual country connect) and that config
                    // failed to pass data, automatically fall back to the next server in that country.
                    if (currentCountryFilter.isNotBlank() && mode == "proxy") {
                        if (currentServerId > 0L) {
                            ServerBlacklistStore.markBad(this@SolanVpnService, currentServerId)
                            val netKey = NetworkFingerprint.current(this@SolanVpnService)
                            ServerProbeCacheStore.update(this@SolanVpnService) {
                                it.invalidateServer(netKey, currentServerId, System.currentTimeMillis())
                            }
                        }
                        message = BestLocationPolicy.MSG_NEXT_SERVER
                        push()
                        val saved = VpnFiles.desired(this@SolanVpnService) ?: return@post
                        val nextBundle = bundleOf(saved).apply {
                            putBoolean(EXTRA_REPLACE, true)
                            putBoolean(EXTRA_AUTO_SELECT, true)
                            putString(EXTRA_COUNTRY_FILTER, currentCountryFilter)
                        }
                        connect(nextBundle)
                    } else {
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
     * Returns positive delay in ms on success (or 1L for HTTP proxy fallback), or -1L on failure.
     */
    private fun verifyTunnelDataDelay(core: CoreController, sanctionedOnly: Boolean, token: Int): Long {
        if (cancelConnect.get() || generation.get() != token) return -1L
        val timeoutMs = BestLocationPolicy.TUNNEL_VERIFY_TIMEOUT_MS
        for (url in BestLocationPolicy.PROBE_URLS) {
            if (cancelConnect.get() || generation.get() != token) return -1L
            val delay = measureCoreDelayWithTimeout(core, url, timeoutMs, token)
            if (delay > 0L) return delay
        }
        if (!sanctionedOnly && !cancelConnect.get() && generation.get() == token) {
            if (httpProxyVerify(XrayConfig.HTTP_PORT, "www.gstatic.com", "/generate_204", 2500)) return 1L
            if (httpProxyVerify(XrayConfig.HTTP_PORT, "cp.cloudflare.com", "/", 2500)) return 1L
        }
        return -1L
    }

    private fun verifyTunnelData(core: CoreController, sanctionedOnly: Boolean, token: Int): Boolean {
        return verifyTunnelDataDelay(core, sanctionedOnly, token) > 0L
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

    /**
     * High-concurrency TCP sweep (48 threads, 900 ms per socket, 1.5 s hard deadline,
     * early stop once 32 responsive hosts are found).
     */
    private fun tcpPingAll(servers: List<com.solanvpn.app.data.ServerNode>, token: Int): Map<Long, Int> {
        if (servers.isEmpty()) return emptyMap()
        val results = java.util.concurrent.ConcurrentHashMap<Long, Int>()
        val hits = AtomicInteger(0)
        val stopEarly = AtomicBoolean(false)
        val threads = FastConnectPolicy.TCP_SWEEP_CONCURRENCY.coerceAtMost(servers.size.coerceAtLeast(1))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val done = java.util.concurrent.ExecutorCompletionService<Unit>(pool)
        try {
            for (node in servers) {
                done.submit {
                    if (cancelConnect.get() || generation.get() != token || stopEarly.get()) return@submit
                    val ms = tcpPing(node.host, if (node.port > 0) node.port else 443, FastConnectPolicy.TCP_SWEEP_TIMEOUT_MS)
                    val clean = if (ms in 0 until 9999) ms else -1
                    results[node.id] = clean
                    if (clean >= 0 && hits.incrementAndGet() >= FastConnectPolicy.TCP_SWEEP_ENOUGH_HITS) {
                        stopEarly.set(true)
                    }
                }
            }
            val deadline = SystemClock.elapsedRealtime() + FastConnectPolicy.TCP_SWEEP_DEADLINE_MS
            var finished = 0
            while (finished < servers.size) {
                if (cancelConnect.get() || generation.get() != token || stopEarly.get()) break
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0L) break
                val f = done.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                finished += 1
                runCatching { f.get() }
            }
        } finally {
            stopEarly.set(true)
            pool.shutdownNow()
        }
        return results
    }

    /**
     * Probes candidates in parallel and stops early (retained for failover compatibility).
     */
    private fun measureRealDelays(
        candidates: List<com.solanvpn.app.data.ServerNode>,
        dns: List<String>,
        fragment: String,
        token: Int,
    ): Map<Long, Long> {
        if (candidates.isEmpty()) return emptyMap()
        val results = HashMap<Long, Long>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(candidates.size.coerceAtMost(12))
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

    private fun disconnect(user: Boolean, stopAttemptId: Long = 0L, stopStartId: Int = -1) {
        if (stopAttemptId > 0L && currentAttemptId > 0L && stopAttemptId < currentAttemptId) {
            logDiag("disconnect_stale_aborted", detail = "stop=$stopAttemptId")
            return
        }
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
        // Flush usage off the blocking teardown path so a quick reconnect is never delayed.
        val app = applicationContext
        Thread({
            try {
                UsageFlush.flush(app)
            } catch (_: Throwable) {
            }
        }, "solan-usage-disconnect-flush").apply { isDaemon = true }.start()
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForeground = false
        lastNotifText = null
        val sid = if (stopStartId > 0) stopStartId else latestStartId
        if (sid > 0) stopSelfResult(sid) else stopSelf()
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
        isForeground = false
        lastNotifText = null
        if (latestStartId > 0) stopSelfResult(latestStartId) else stopSelf()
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
            attemptId = currentAttemptId,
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
            putLong("attemptId", status.attemptId)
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
            raw.contains("ساخت تونل") -> raw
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

    private fun tcpPing(host: String, port: Int, timeoutMs: Int = 1500): Int {
        val started = SystemClock.elapsedRealtime()
        return try {
            java.net.Socket().use { socket ->
                // Keep the probe outside the tunnel even if per-app rules change.
                runCatching { protect(socket) }
                socket.connect(java.net.InetSocketAddress(host, port), timeoutMs)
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
            isForeground = true
            lastNotifText = text
            return true
        } catch (error: Throwable) {
            isForeground = false
            logDiag(stage = "service_promote", phase = "Error", error = error)
            message = "اتصال برقرار نشد: سرویس اتصال شروع نشد"
            machine.fail()
            push()
            if (latestStartId > 0) stopSelfResult(latestStartId) else stopSelf()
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
            putLong(EXTRA_ATTEMPT_ID, json.optLong("attemptId", 0L))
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
        const val EXTRA_ATTEMPT_ID = "attemptId"
        private const val CHANNEL = "solan_vpn"
        private const val NOTIF_ID = 41
        private const val MAX_FAILURES = 3
    }
}
