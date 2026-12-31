package com.solanvpn.app.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Computes a privacy-safe key for the active network (Wi-Fi SSID if readable, or cellular carrier),
 * so probe caches and working-protocol stats are scoped per network.
 */
object NetworkFingerprint {
    fun current(context: Context): String {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "default"
            // Find the active non-VPN network if possible so the key stays identical while VPN is up.
            val caps = activeUnderlyingCapabilities(cm) ?: return "default"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    val ssid = readWifiSsid(context)
                    if (ssid.isNotBlank()) "wifi:$ssid" else "wifi:default"
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    val carrier = readCarrier(context)
                    if (carrier.isNotBlank()) "cell:$carrier" else "cell:default"
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                else -> "other"
            }
        } catch (_: Throwable) {
            "default"
        }
    }

    private fun activeUnderlyingCapabilities(cm: ConnectivityManager): NetworkCapabilities? {
        val active = cm.activeNetwork
        val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return activeCaps
        }
        @Suppress("DEPRECATION")
        val all = runCatching { cm.allNetworks }.getOrNull().orEmpty()
        for (net in all) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return caps
            }
        }
        return activeCaps
    }

    @Suppress("DEPRECATION")
    private fun readWifiSsid(context: Context): String {
        return try {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return ""
            val raw = wm.connectionInfo?.ssid?.trim()?.removePrefix(""")?.removeSuffix(""")?.trim().orEmpty()
            if (raw.isBlank() || raw.equals("<unknown ssid>", ignoreCase = true) || raw == "0x") {
                ""
            } else {
                raw.lowercase(Locale.US).take(48)
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readCarrier(context: Context): String {
        return try {
            val tm = context.getSystemService(TelephonyManager::class.java) ?: return ""
            val op = tm.networkOperator?.trim().orEmpty()
            val name = tm.networkOperatorName?.trim().orEmpty()
            val combined = when {
                op.isNotBlank() && name.isNotBlank() -> "$op:$name"
                op.isNotBlank() -> op
                name.isNotBlank() -> name
                else -> tm.simOperator?.trim().orEmpty()
            }
            combined.lowercase(Locale.US).replace(Regex("[^a-z0-9:_-]"), "").take(48)
        } catch (_: Throwable) {
            ""
        }
    }
}

/**
 * Cross-process atomic file-backed store for [ServerProbeCache], shared between UI and :vpn processes.
 */
object ServerProbeCacheStore {
    private const val FILE_NAME = "probe-cache-v1.json"
    private val lock = Any()

    fun load(context: Context, nowMs: Long = System.currentTimeMillis()): ServerProbeCache {
        synchronized(lock) {
            return loadLocked(context, nowMs)
        }
    }

    fun update(context: Context, nowMs: Long = System.currentTimeMillis(), mutator: (ServerProbeCache) -> Unit) {
        synchronized(lock) {
            val cache = loadLocked(context, nowMs)
            mutator(cache)
            saveLocked(context, cache, nowMs)
        }
    }

    private fun loadLocked(context: Context, nowMs: Long): ServerProbeCache {
        val cache = ServerProbeCache()
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return cache
        try {
            cache.loadFromJson(JSONObject(file.readText()), nowMs)
        } catch (_: Throwable) {
        }
        return cache
    }

    private fun saveLocked(context: Context, cache: ServerProbeCache, nowMs: Long) {
        try {
            val payload = cache.toJson(nowMs).toString()
            val file = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(payload)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) file.writeText(payload)
        } catch (_: Throwable) {
        }
    }
}
