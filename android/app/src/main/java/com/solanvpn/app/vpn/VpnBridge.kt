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
import com.solanvpn.app.data.VpnFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
        )
    }
}

class VpnBridge(private val context: Context) {
    private val app = context.applicationContext
    private val _status = MutableStateFlow(VpnStatus())
    val status: StateFlow<VpnStatus> = _status
    private var service: Messenger? = null
    private var pending: Bundle? = null
    private var bound = false
    private var listening = false
    private var connectStartedAt = 0L
    private var seq = 0L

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
                    ),
                )
            } else {
                refreshFromDisk()
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) return
            service = Messenger(binder)
            send(REGISTER, null)
            pending?.let {
                send(CONNECT, it)
                pending = null
            }
            send(QUERY, null)
            refreshFromDisk()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refreshFromDisk()
        }
    }

    fun bind() {
        listen()
        refreshFromDisk()
        if (bound) return
        val intent = Intent().setClassName(app, SERVICE)
        bound = try {
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: Throwable) {
            false
        }
    }

    fun unbind() {
        if (listening) {
            try {
                app.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
            listening = false
        }
        if (!bound) return
        try {
            app.unbindService(connection)
        } catch (_: Throwable) {
        }
        bound = false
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
        connectStartedAt = System.currentTimeMillis()
        seq = connectStartedAt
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
            at = connectStartedAt,
            serverId = serverId,
        )
        _status.value = connecting
        VpnStatusStore.write(app, connecting)
        VpnFiles.writeDesired(app, config, mode, title, excluded, allowed, dns, serverId, autoSelect, countryFilter)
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
        }
        val intent = Intent().setClassName(app, SERVICE)
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
        } catch (_: Throwable) {
            _status.value = _status.value.copy(phase = VpnPhase.Error, message = "اتصال برقرار نشد: سرویس اتصال شروع نشد")
            return
        }
        if (service != null) send(CONNECT, bundle) else {
            pending = bundle
            bind()
        }
    }

    fun disconnect() {
        connectStartedAt = 0L
        pending = null
        val stopped = _status.value.copy(phase = VpnPhase.Disconnected, message = "", since = 0L, seq = System.currentTimeMillis(), at = System.currentTimeMillis())
        _status.value = stopped
        VpnStatusStore.write(app, stopped)
        VpnFiles.clearDesired(app)
        if (service != null) send(DISCONNECT, null)
        val intent = Intent().setClassName(app, SERVICE).setAction(STOP)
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
            desired = VpnFiles.desired(app) != null || prev.phase == VpnPhase.Connecting,
            connectStartedAt = connectStartedAt,
            now = now,
        )
        if (merged.phase != VpnPhase.Connecting) {
            if (merged.phase != VpnPhase.Connected) connectStartedAt = 0L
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
        }
    }

    companion object {
        const val SERVICE = "com.solanvpn.app.vpn.SolanVpnService"
        const val STOP = "com.solanvpn.app.STOP"
        const val REGISTER = 1
        const val CONNECT = 2
        const val DISCONNECT = 3
        const val STATUS = 4
        const val QUERY = 5
    }
}
