package com.solanvpn.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.solanvpn.app.MainActivity
import com.solanvpn.app.R
import com.solanvpn.app.data.PrefsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PingOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var bubble: LinearLayout? = null
    private var label: TextView? = null
    private var dot: View? = null
    private var window: WindowManager? = null
    private var loop: Job? = null
    private var attach: Job? = null
    private var loopId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!promote()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        attach?.cancel()
        attach = scope.launch {
            val stored = withContext(Dispatchers.IO) { PrefsStore(this@PingOverlayService).flow.first() }
            if (!showBubble(stored.overlayX, stored.overlayY)) {
                stopSelf()
                return@launch
            }
            startLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        loopId += 1
        loop?.cancel()
        attach?.cancel()
        scope.cancel()
        bubble?.let { view ->
            try {
                window?.removeView(view)
            } catch (_: Throwable) {
            }
        }
        bubble = null
        OverlayState.update { it.copy(running = false, enabled = false, lastPingMs = -1) }
        super.onDestroy()
    }

    private fun startLoop() {
        val id = ++loopId
        loop?.cancel()
        loop = scope.launch {
            while (isActive && id == loopId) {
                val started = SystemClock.elapsedRealtime()
                val prefs = withContext(Dispatchers.IO) { PrefsStore(this@PingOverlayService).flow.first() }
                val seconds = OverlayPing.cleanInterval(prefs.overlaySeconds)
                val host = OverlayPing.targetOf(prefs.overlayHost).host
                val connected = VpnStatusStore.read(this@PingOverlayService)?.phase == VpnPhase.Connected
                val ms = withContext(Dispatchers.IO) { OverlayPing.measure(connected, host) }
                if (id != loopId || !isActive) return@launch
                render(ms)
                OverlayState.publish(
                    OverlayLive(
                        enabled = true,
                        running = true,
                        lastPingMs = ms,
                        quality = OverlayPing.quality(ms),
                        intervalSec = seconds,
                        target = host,
                    ),
                )
                val remain = seconds * 1000L - (SystemClock.elapsedRealtime() - started)
                delay(remain.coerceAtLeast(200L))
            }
        }
    }

    private fun render(ms: Int) {
        label?.text = OverlayPing.label(ms)
        val color = when (OverlayPing.quality(ms)) {
            "green" -> Color.parseColor("#2EE6A6")
            "orange" -> Color.parseColor("#FFB020")
            else -> Color.parseColor("#FF5A6A")
        }
        (dot?.background as? GradientDrawable)?.setColor(color)
    }

    private fun showBubble(x: Int, y: Int): Boolean {
        if (bubble != null) return true
        val manager = getSystemService(WindowManager::class.java) ?: return false
        window = manager
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6101522"))
                cornerRadius = 40 * density
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
        }
        val mark = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#8A93A8"))
            }
        }
        val text = TextView(this).apply {
            text = OverlayPing.waitingLabel()
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding((8 * density).toInt(), 0, 0, 0)
        }
        row.addView(mark, LinearLayout.LayoutParams((10 * density).toInt(), (10 * density).toInt()))
        row.addView(text)
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        layout.gravity = Gravity.TOP or Gravity.START
        layout.x = x
        layout.y = y
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        fun persist() {
            scope.launch(Dispatchers.IO) {
                PrefsStore(this@PingOverlayService).update {
                    it[PrefsStore.Keys.overlayX] = layout.x
                    it[PrefsStore.Keys.overlayY] = layout.y
                }
            }
        }
        row.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = layout.x
                    startY = layout.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dx * dx + dy * dy > slop * slop) dragged = true
                    if (dragged) {
                        layout.x = startX + dx.toInt()
                        layout.y = startY + dy.toInt()
                        try {
                            manager.updateViewLayout(row, layout)
                        } catch (_: Throwable) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) {
                        persist()
                    } else if (event.action == MotionEvent.ACTION_UP) {
                        val open = Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(open)
                    }
                    true
                }
                else -> false
            }
        }
        return try {
            manager.addView(row, layout)
            bubble = row
            label = text
            dot = mark
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun promote(): Boolean {
        return try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && manager?.getNotificationChannel(CHANNEL) == null) {
                manager?.createNotificationChannel(NotificationChannel(CHANNEL, "پینگ روی صفحه", NotificationManager.IMPORTANCE_LOW))
            }
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
            val notification = builder
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("پینگ روی صفحه")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        const val ACTION_STOP = "com.solanvpn.app.OVERLAY_STOP"
        const val ACTION_REFRESH = "com.solanvpn.app.OVERLAY_REFRESH"
        const val EXTRA_HOST = "host"
        const val EXTRA_SECONDS = "seconds"
        private const val CHANNEL = "solan_ping"
        private const val NOTIF_ID = 42
    }
}
