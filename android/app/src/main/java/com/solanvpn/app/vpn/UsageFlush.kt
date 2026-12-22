package com.solanvpn.app.vpn

import android.content.Context
import android.os.Build
import com.solanvpn.app.data.SolanApi
import org.json.JSONObject
import java.io.File

object UsageAuth {
    private const val FILE = "usage-auth.json"

    fun write(context: Context, apiBase: String, token: String, deviceId: String) {
        if (token.isBlank() || deviceId.isBlank() || apiBase.isBlank()) return
        val json = JSONObject()
            .put("api", apiBase)
            .put("token", token)
            .put("device", deviceId)
        val file = File(context.filesDir, FILE)
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(json.toString())
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) file.writeText(json.toString())
    }

    fun read(context: Context): Triple<String, String, String>? {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            val api = json.optString("api")
            val token = json.optString("token")
            val device = json.optString("device")
            if (api.isBlank() || token.isBlank() || device.isBlank()) null else Triple(api, token, device)
        } catch (_: Throwable) {
            null
        }
    }
}

object UsageFlush {
    fun flush(context: Context): Boolean {
        val counters = UsageLedger.read(context)
        if (counters.unflushed() <= 0L && counters.lifetimeTotal <= 0L) return true
        val auth = UsageAuth.read(context) ?: return false
        return try {
            val model = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").take(120)
            val account = SolanApi().heartbeat(
                auth.first,
                auth.second,
                auth.third,
                model,
                counters.lifetimeUp,
                counters.lifetimeDown,
            )
            UsageLedger.markReported(context, counters.lifetimeUp, counters.lifetimeDown)
            val cache = com.solanvpn.app.data.CacheStore(context)
            val session = cache.load()
            if (session != null) cache.save(session.copy(account = account))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
