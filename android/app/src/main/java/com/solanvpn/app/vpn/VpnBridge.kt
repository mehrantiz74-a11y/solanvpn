package com.solanvpn.app.vpn

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.core.content.ContextCompat
import com.solanvpn.app.data.DiagnosticStore
import com.solanvpn.app.data.ErrorReportPolicy
import com.solanvpn.app.data.VpnFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

data class VpnStatus(
    val phase: VpnPhase = VpnPhase.Disconnected,
    val message: String = "",
    val mode: String = "proxy",
    val title: String = "",
    val up: Long = 0L,
    val down: Long = 0L,
    val since: Long = 0L,
    val seq: Long = 0L,
    val at: Long = 0L,
    val serverId: Long = 0L,
    val attemptId: Long = 0L,
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("phase", phase.name)
        .put("message", message)
        .put("mode", mode)
        .put("title", title)
        .put("up", up)
        .put("down", down)
        .put("since", since)
        .put("seq", seq)
        .put("at", at)
        .put("serverId", serverId)
        .put("attemptId", attemptId)

    companion object {
        fun fromJson(json: org.json.JSONObject): VpnStatus = VpnStatus(
            phase = runCatching { VpnPhase.valueOf(json.optString("phase")) }.getOrDefault(VpnPhase.Disconnected),
            message = json.optString("message"),
            mode = json.optString("mode", "proxy"),
            title = json.optString("title"),
            up = json.optLong("up"),
            down = json.optLong("down"),
            since = json.optLong("since"),
            seq = json.optLong("seq"),
            at = json.optLong("at"),
            serverId = json.optLong("serverId"),
            attemptId = json.optLong("attemptId"),
        )
    }
}

class VpnBridge(private val context: Context) {
    private val app = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _status = MutableStateFlow(VpnStatus())
    val status: StateFlow<VpnStatus> = _status
    private val attemptGen = AtomicLong(System.currentTimeMillis() * 1000L)
    @Volatile private var activeAttemptId = 0L
    @Volatile private var service: Messenger? = null
    @Volatile private var pending: Bundle? = null
    @Volatile private var bound = false
    @Volatile private var bindingInProgress = false
    private var listening = false
    private var connectStartedAt = 0L
    private var seq = 0L
    private var pendingRetry: Runnable? = null

    private fun nextAttemptId(): Long = attemptGen.incrementAndGet()

    private fun cancelPendingRetry() {
        pendingRetry?.let { mainHandler.removeCallbacks(it) }
        pendingRetry = null
    }

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == STATUS) {
            msg.data.classLoader = VpnBridge::class.java.classLoader
            apply(fromBundle(msg.data))
        }
        true
    })

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VpnStatusStore.ACTION) return
            val phase = intent.getStringExtra("phase")
            if (!phase.isNullOrBlank()) {
                apply(
                    VpnStatus(
                        phase = runCatching { VpnPhase.valueOf(phase) }.getOrDefault(VpnPhase.Disconnected),
                        message = intent.getStringExtra("message").orEmpty(),
                        mode = intent.getStringExtra("mode") ?: "proxy",
                        title = intent.getStringExtra("title").orEmpty(),
                        up = intent.getLongExtra("up", 0L),
                        down = intent.getLongExtra("down", 0L),
                        since = intent.getLongExtra("since", 0L),
                        seq = intent.getLongExtra("seq", 0L),
                        at = intent.getLongExtra("at", 0L),
                        serverId = intent.getLongExtra("serverId", 0L),
                        attemptId = intent.getLongExtra("attemptId", 0L),
                    ),
                )
            } else {
                refreshFromDisk()
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingInProgress = false
            if (binder == null) {
                bound = false
                service = null
                return
            }
            bound = true
            service = Messenger(binder)
            send(REGISTER, null)
            val queued = pending
            if (queued != null) {
                pending = null
                val queuedAttempt = queued.getLong("attemptId", 0L)
                if (queuedAttempt == 0L || queuedAttempt >= activeAttemptId) {
                    send(CONNECT, queued)
                }
            }
            send(QUERY, null)
            refreshFromDisk()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
            bindingInProgress = false
            refreshFromDisk()
        }

        override fun onBindingDied(name: ComponentName?) {
            service = null
            bound = false
            bindingInProgress = false
            runCatching { app.unbindService(this) }
            refreshFromDisk()
        }

        override fun onNullBinding(name: ComponentName?) {
            service = null
            bound = false
            bindingInProgress = false
            refreshFromDisk()
        }
    }

    fun bind() {
        listen()
        refreshFromDisk()
        if (bound || bindingInProgress) return
        bindingInProgress = true
        val intent = Intent().setClassName(app, SERVICE)
        val ok = try {
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            bound = false
            bindingInProgress = false
        }
    }

    fun unbind() {
        cancelPendingRetry()
        if (listening) {
            try {
                app.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
            listening = false
        }
        if (!bound && !bindingInProgress) return
        try {
            app.unbindService(connection)
        } catch (_: Throwable) {
        }
        bound = false
        bindingInProgress = false
        service = null
    }

    fun connect(
        config: String,
        mode: String,
        title: String,
        excluded: List<String>,
        allowed: List<String>,
        dns: List<String>,
        replace: Boolean = false,
        serverId: Long = 0L,
        autoSelect: Boolean = false,
        countryFilter: String = "",
    ) {
        val current = _status.value.phase
        if (current == VpnPhase.Disconnecting) return
        if (!replace && (current == VpnPhase.Connecting || current == VpnPhase.Connected)) return
        cancelPendingRetry()
        val now = System.currentTimeMillis()
        val attemptId = nextAttemptId()
        activeAttemptId = attemptId
        connectStartedAt = now
        seq = now
        val connecting = _status.value.copy(
            phase = VpnPhase.Connecting,
            message = when {
                autoSelect -> BestLocationPolicy.MSG_TESTING
                replace -> "در حال اعمال تغییر"
                else -> ""
            },
            title = title,
            mode = mode,
            seq = seq,
            at = now,
            serverId = serverId,
            attemptId = attemptId,
        )
        _status.value = connecting
        VpnStatusStore.write(app, connecting)
        VpnFiles.writeDesired(
            app, config, mode, title, excluded, allowed, dns,
            serverId = serverId,
            autoSelect = autoSelect,
            countryFilter = countryFilter,
            attemptId = attemptId,
        )
        val bundle = Bundle().apply {
            putString("config", config)
            putString("mode", mode)
            putString("title", title)
            putStringArrayList("excluded", ArrayList(excluded))
            putStringArrayList("allowed", ArrayList(allowed))
            putStringArrayList("dns", ArrayList(dns.ifEmpty { listOf("1.1.1.1") }))
            putBoolean("replace", replace)
            putLong("serverId", serverId)
            putBoolean("autoSelect", autoSelect)
            putString("countryFilter", countryFilter)
            putLong("attemptId", attemptId)
        }
        val intent = Intent().setClassName(app, SERVICE)
            .setAction(CONNECT_ACTION)
            .putExtra("attemptId", attemptId)
        startForegroundServiceWithRetry(
            intent = intent,
            bundle = bundle,
            title = title,
            mode = mode,
            serverId = serverId,
            attemptId = attemptId,
            startedAtMs = now,
            retryIndex = 0,
        )
    }

    private fun startForegroundServiceWithRetry(
        intent: Intent,
        bundle: Bundle,
        title: String,
        mode: String,
        serverId: Long,
        attemptId: Long,
        startedAtMs: Long,
        retryIndex: Int,
    ) {
        if (activeAttemptId != attemptId) return
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
        } catch (error: Throwable) {
            val elapsed = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            DiagnosticStore.append(
                app,
                ErrorReportPolicy.formatConnectEvent(
                    stage = "bridge_start_fgs",
                    phase = "Connecting",
                    attemptId = attemptId,
                    elapsedMs = elapsed,
                    error = error,
                    detail = "retry_index=$retryIndex",
                ),
            )
            val delayMs = VpnConnectPolicy.foregroundStartRetryDelayMs(retryIndex)
            if (delayMs != null && activeAttemptId == attemptId) {
                val retry = Runnable {
                    pendingRetry = null
                    if (activeAttemptId != attemptId) return@Runnable
                    if (_status.value.phase != VpnPhase.Connecting) return@Runnable
                    startForegroundServiceWithRetry(
                        intent = intent,
                        bundle = bundle,
                        title = title,
                        mode = mode,
                        serverId = serverId,
                        attemptId = attemptId,
                        startedAtMs = startedAtMs,
                        retryIndex = retryIndex + 1,
                    )
                }
                pendingRetry = retry
                mainHandler.postDelayed(retry, delayMs)
                return
            }
            failConnectStart(title, mode, serverId, attemptId, error, elapsed)
            return
        }
        val elapsed = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        if (retryIndex > 0) {
            DiagnosticStore.append(
                app,
                ErrorReportPolicy.formatConnectEvent(
                    stage = "bridge_start_fgs_recovered",
                    phase = "Connecting",
                    attemptId = attemptId,
                    elapsedMs = elapsed,
                    detail = "retry_index=$retryIndex",
                ),
            )
        }
        if (service != null) {
            send(CONNECT, bundle)
        } else {
            pending = bundle
            bind()
        }
    }

    private fun failConnectStart(
        title: String,
        mode: String,
        serverId: Long,
        attemptId: Long,
        error: Throwable,
        elapsedMs: Long,
    ) {
        if (activeAttemptId != attemptId) return
        cancelPendingRetry()
        connectStartedAt = 0L
        pending = null
        VpnFiles.clearDesired(app)
        val now = System.currentTimeMillis()
        seq = now
        val err = VpnStatus(
            phase = VpnPhase.Error,
            message = "اتصال برقرار نشد: سرویس اتصال شروع نشد",
            mode = mode,
            title = title,
            up = 0L,
            down = 0L,
            since = 0L,
            seq = seq,
            at = now,
            serverId = serverId,
            attemptId = attemptId,
        )
        _status.value = err
        VpnStatusStore.write(app, err)
        DiagnosticStore.append(
            app,
            ErrorReportPolicy.formatConnectEvent(
                stage = "bridge_start_fgs_failed",
                phase = "Error",
                attemptId = attemptId,
                elapsedMs = elapsedMs,
                error = error,
                detail = "serverId=$serverId",
            ),
        )
    }

    fun disconnect() {
        cancelPendingRetry()
        val now = System.currentTimeMillis()
        val stopAttemptId = nextAttemptId()
        activeAttemptId = stopAttemptId
        connectStartedAt = 0L
        pending = null
        seq = now
        val stopped = _status.value.copy(
            phase = VpnPhase.Disconnected,
            message = "",
            since = 0L,
            seq = now,
            at = now,
            attemptId = stopAttemptId,
        )
        _status.value = stopped
        VpnStatusStore.write(app, stopped)
        VpnFiles.clearDesired(app)
        val stopBundle = Bundle().apply { putLong("attemptId", stopAttemptId) }
        if (service != null) send(DISCONNECT, stopBundle)
        val intent = Intent().setClassName(app, SERVICE)
            .setAction(STOP)
            .putExtra("attemptId", stopAttemptId)
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
        } catch (_: Throwable) {
        }
        if (service == null) bind()
    }

    fun queryService() {
        bind()
        send(QUERY, null)
        refreshFromDisk()
    }

    fun refreshFromDisk() {
        val merged = VpnConnectPolicy.merge(
            local = _status.value,
            disk = VpnStatusStore.read(app),
            osVpn = VpnStatusStore.osHasVpn(app),
            desired = VpnFiles.desired(app) != null,
            connectStartedAt = connectStartedAt,
            now = System.currentTimeMillis(),
        )
        if (merged.phase == VpnPhase.Connected || merged.phase == VpnPhase.Disconnected || merged.phase == VpnPhase.Error) {
            if (merged.phase != VpnPhase.Connecting) connectStartedAt = if (merged.phase == VpnPhase.Connected) connectStartedAt else 0L
        }
        apply(merged)
    }

    private fun listen() {
        if (listening) return
        val filter = IntentFilter(VpnStatusStore.ACTION)
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        listening = true
    }

    private fun apply(status: VpnStatus) {
        if (status.attemptId > 0L && activeAttemptId > 0L && status.attemptId < activeAttemptId) {
            return
        }
        val prev = _status.value
        val now = System.currentTimeMillis()
        // When :vpn reports active Connecting progress (e.g. moving to the next best-location
        // candidate or verifying tunnel data), refresh the local connect deadline.
        if (status.phase == VpnPhase.Connecting && status.seq > prev.seq &&
            (status.message != prev.message || status.title != prev.title)
        ) {
            connectStartedAt = now
        }
        val merged = VpnConnectPolicy.merge(
            local = prev,
            disk = status,
            osVpn = VpnStatusStore.osHasVpn(app),
            desired = VpnFiles.desired(app) != null,
            connectStartedAt = connectStartedAt,
            now = now,
        )
        if (merged.phase != VpnPhase.Connecting) {
            if (merged.phase != VpnPhase.Connected) connectStartedAt = 0L
            if (merged.phase == VpnPhase.Error || merged.phase == VpnPhase.Disconnected) {
                cancelPendingRetry()
            }
        }
        _status.value = merged
    }

    private fun fromBundle(data: Bundle) = VpnStatus(
        phase = runCatching { VpnPhase.valueOf(data.getString("phase").orEmpty()) }.getOrDefault(VpnPhase.Disconnected),
        message = data.getString("message").orEmpty(),
        mode = data.getString("mode") ?: "proxy",
        title = data.getString("title").orEmpty(),
        up = data.getLong("up"),
        down = data.getLong("down"),
        since = data.getLong("since"),
        seq = data.getLong("seq"),
        at = data.getLong("at"),
        serverId = data.getLong("serverId"),
        attemptId = data.getLong("attemptId"),
    )

    private fun send(what: Int, data: Bundle?) {
        val target = service ?: return
        val msg = Message.obtain(null, what)
        msg.replyTo = incoming
        if (data != null) msg.data = data
        try {
            target.send(msg)
        } catch (_: Throwable) {
            service = null
            bound = false
            bindingInProgress = false
            if (what == CONNECT && data != null) {
                val cmdAttempt = data.getLong("attemptId", 0L)
                if (cmdAttempt == 0L || cmdAttempt >= activeAttemptId) {
                    pending = data
                }
            }
            bind()
        }
    }

    companion object {
        const val SERVICE = "com.solanvpn.app.vpn.SolanVpnService"
        const val CONNECT_ACTION = "com.solanvpn.app.CONNECT"
        const val STOP = "com.solanvpn.app.STOP"
        const val REGISTER = 1
        const val CONNECT = 2
        const val DISCONNECT = 3
        const val STATUS = 4
        const val QUERY = 5
    }
}
