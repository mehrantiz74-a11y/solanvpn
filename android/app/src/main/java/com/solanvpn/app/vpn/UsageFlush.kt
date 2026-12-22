package com.solanvpn.app.vpn

import android.content.Context
import android.os.Build
import com.solanvpn.app.data.HeartbeatResult
import com.solanvpn.app.data.SolanApi
import com.solanvpn.app.security.KeyVault
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

object UsageAuth {
    private const val FILE = "usage-auth.json"

    fun looksPlaintext(raw: ByteArray): Boolean {
        val text = raw.toString(Charsets.UTF_8).trimStart()
        return text.startsWith("{")
    }

    @Synchronized
    fun write(context: Context, apiBase: String, token: String, deviceId: String) {
        if (token.isBlank() || deviceId.isBlank() || apiBase.isBlank()) return
        val json = JSONObject()
            .put("api", apiBase)
            .put("token", token)
            .put("device", deviceId)
        val blob = KeyVault.cipher(context).encrypt(json.toString().toByteArray())
        val file = File(context.filesDir, FILE)
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeBytes(blob)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) file.writeBytes(blob)
    }

    @Synchronized
    fun read(context: Context): Triple<String, String, String>? {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return null
        return try {
            val raw = file.readBytes()
            val plain = if (looksPlaintext(raw)) {
                raw
            } else {
                KeyVault.cipher(context).decrypt(raw)
            }
            val json = JSONObject(String(plain))
            val api = com.solanvpn.app.data.canonicalApiBase(json.optString("api"))
            val token = json.optString("token")
            val device = json.optString("device")
            if (api.isBlank() || token.isBlank() || device.isBlank()) {
                null
            } else {
                if (looksPlaintext(raw)) write(context, api, token, device)
                Triple(api, token, device)
            }
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun clear(context: Context) {
        val file = File(context.filesDir, FILE)
        if (file.exists()) file.delete()
        File(context.filesDir, "$FILE.tmp").delete()
    }
}

object UsageFlush {
    private val lock = Any()

    fun flush(context: Context): Boolean = guarded(context) {
        reportLocked(context) != null || UsageAuth.read(context) == null
    }

    fun report(context: Context): HeartbeatResult? = guarded(context) {
        reportLocked(context)
    }

    fun clearSession(context: Context) = guarded(context) {
        UsageAuth.clear(context)
        UsageLedger.clear(context)
    }

    private fun <T> guarded(context: Context, block: () -> T): T = synchronized(lock) {
        val lockFile = File(context.filesDir, "usage-report.lock")
        RandomAccessFile(lockFile, "rw").use { handle ->
            handle.channel.lock().use { block() }
        }
    }

    private fun reportLocked(context: Context): HeartbeatResult? {
        val auth = UsageAuth.read(context) ?: return null
        val counters = UsageLedger.read(context)
        return try {
            val model = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").take(120)
            val result = SolanApi().heartbeat(
                auth.first,
                auth.second,
                auth.third,
                model,
                counters.lifetimeUp,
                counters.lifetimeDown,
                trafficResetEpoch = counters.epoch,
            )
            UsageLedger.bindAccount(context, result.account.username, result.trafficResetEpoch)
            val latest = UsageLedger.read(context)
            if (latest.lifetimeUp == counters.lifetimeUp && latest.lifetimeDown == counters.lifetimeDown) {
                UsageLedger.markReported(context, counters.lifetimeUp, counters.lifetimeDown)
            }
            val cache = com.solanvpn.app.data.CacheStore(context)
            val session = cache.load()
            if (session != null) cache.save(session.copy(account = result.account))
            result
        } catch (_: Throwable) {
            null
        }
    }
}
