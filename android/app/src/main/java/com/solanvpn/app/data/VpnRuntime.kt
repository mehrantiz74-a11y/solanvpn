package com.solanvpn.app.data

import android.content.Context
import org.json.JSONObject
import java.io.File

data class VpnRuntimePrefs(
    val fragment: String = "off",
    val blockAds: Boolean = false,
    val reconnectDrop: Boolean = true,
    val failover: Boolean = true,
    val pingAlert: Boolean = false,
    val pingLimit: Int = 500,
    val notifyChrono: Boolean = true,
    val notifySpeed: Boolean = true,
    val statusIcon: String = "shield",
    val bootReconnect: Boolean = false,
    val lastConnected: Boolean = false,
)

object VpnRuntime {
    fun write(context: Context, prefs: VpnRuntimePrefs) {
        val json = JSONObject()
            .put("fragment", prefs.fragment)
            .put("blockAds", prefs.blockAds)
            .put("reconnectDrop", prefs.reconnectDrop)
            .put("failover", prefs.failover)
            .put("pingAlert", prefs.pingAlert)
            .put("pingLimit", prefs.pingLimit)
            .put("notifyChrono", prefs.notifyChrono)
            .put("notifySpeed", prefs.notifySpeed)
            .put("statusIcon", prefs.statusIcon)
            .put("bootReconnect", prefs.bootReconnect)
            .put("lastConnected", prefs.lastConnected)
        File(context.filesDir, "vpn-runtime.json").writeText(json.toString())
    }

    fun read(context: Context): VpnRuntimePrefs {
        val file = File(context.filesDir, "vpn-runtime.json")
        if (!file.exists()) return VpnRuntimePrefs()
        return try {
            val json = JSONObject(file.readText())
            VpnRuntimePrefs(
                fragment = json.optString("fragment", "off"),
                blockAds = json.optBoolean("blockAds"),
                reconnectDrop = json.optBoolean("reconnectDrop", true),
                failover = json.optBoolean("failover", true),
                pingAlert = json.optBoolean("pingAlert"),
                pingLimit = json.optInt("pingLimit", 500),
                notifyChrono = json.optBoolean("notifyChrono", true),
                notifySpeed = json.optBoolean("notifySpeed", true),
                statusIcon = json.optString("statusIcon", "shield"),
                bootReconnect = json.optBoolean("bootReconnect"),
                lastConnected = json.optBoolean("lastConnected"),
            )
        } catch (_: Throwable) {
            VpnRuntimePrefs()
        }
    }

    fun patch(context: Context, block: (VpnRuntimePrefs) -> VpnRuntimePrefs) {
        write(context, block(read(context)))
    }
}
