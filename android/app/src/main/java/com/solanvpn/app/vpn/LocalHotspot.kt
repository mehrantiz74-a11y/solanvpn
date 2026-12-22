package com.solanvpn.app.vpn

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

object HotspotPermission {
    fun runtimePermission(sdk: Int): String? = when {
        sdk >= 33 -> "android.permission.NEARBY_WIFI_DEVICES"
        sdk >= 26 -> "android.permission.ACCESS_FINE_LOCATION"
        else -> null
    }
}

class LocalHotspot(context: Context) {
    private val app = context.applicationContext
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val main = Handler(Looper.getMainLooper())
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    val active: Boolean get() = reservation != null

    @SuppressLint("MissingPermission")
    fun start(
        onStarted: (ssid: String, password: String) -> Unit,
        onStopped: () -> Unit,
        onFailed: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < 26) {
            onFailed("هات‌اسپات داخل برنامه از اندروید ۸ به بعد کار می‌کند.")
            return
        }
        if (reservation != null) {
            val creds = credentials(reservation!!)
            onStarted(creds.first, creds.second)
            return
        }
        try {
            wifi.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(started: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = started
                        val creds = credentials(started)
                        onStarted(creds.first, creds.second)
                    }

                    override fun onStopped() {
                        reservation = null
                        onStopped()
                    }

                    override fun onFailed(reason: Int) {
                        reservation = null
                        onFailed(failureMessage(reason))
                    }
                },
                main,
            )
        } catch (error: SecurityException) {
            onFailed("اجازهٔ هات‌اسپات داده نشده است.")
        } catch (error: Throwable) {
            onFailed(error.message?.ifBlank { null } ?: "هات‌اسپات داخل برنامه روشن نشد.")
        }
    }

    fun stop() {
        try {
            reservation?.close()
        } catch (_: Throwable) {
        }
        reservation = null
    }

    companion object {
        fun credentials(reservation: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
            if (Build.VERSION.SDK_INT >= 30) {
                val soft = reservation.softApConfiguration
                val ssid = if (Build.VERSION.SDK_INT >= 33) {
                    soft.wifiSsid?.toString().orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    soft.ssid.orEmpty()
                }.trim('"')
                val password = soft.passphrase.orEmpty().trim('"')
                if (ssid.isNotBlank()) return ssid to password
            }
            @Suppress("DEPRECATION")
            val config = reservation.wifiConfiguration
            return config?.SSID.orEmpty().trim('"') to config?.preSharedKey.orEmpty().trim('"')
        }

        fun failureMessage(reason: Int): String = when (reason) {
            WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL -> "کانال وای‌فای برای هات‌اسپات آزاد نیست."
            WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE -> "هات‌اسپات معمولی گوشی روشن است؛ اول آن را خاموش کن یا از همان استفاده کن."
            WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED -> "این گوشی اجازهٔ هات‌اسپات را نمی‌دهد."
            else -> "هات‌اسپات داخل برنامه روشن نشد."
        }
    }
}
