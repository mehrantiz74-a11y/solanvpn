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

    fun flush(context: Context): FlushResult = guarded(context) {
        reportResultLocked(context)
    }

    /**
     * Heartbeat for the UI process. A 401/403 (blocked device, invalid session) is
     * returned as a HeartbeatResult with disconnect = true and authRejected = true
     * instead of being swallowed, so the open app can stop the tunnel too.
     */
    fun report(context: Context): HeartbeatResult? = guarded(context) {
        val outcome = reportResultLocked(context)
        if (outcome.authRejected) {
            HeartbeatResult(
                account = com.solanvpn.app.data.Account(),
                disconnect = true,
                authRejected = true,
                message = outcome.message,
            )
        } else {
            outcome.heartbeat
        }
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
            // Only the bytes that were sent are marked; traffic added meanwhile stays unflushed.
            // A reset epoch or account switch zeroes the ledger, and markReported clamps to it.
            val latest = UsageLedger.read(context)
            if (latest.epoch == counters.epoch && latest.account == counters.account) {
                UsageLedger.markReported(context, counters.lifetimeUp, counters.lifetimeDown)
            }
            val cache = com.solanvpn.app.data.CacheStore(context)
            val session = cache.load()
            if (session != null) cache.save(session.copy(account = result.account))
            result
        } catch (error: com.solanvpn.app.data.ApiException) {
            if (error.status == 401 || error.status == 403) {
                return HeartbeatResult(
                    account = com.solanvpn.app.data.Account(),
                    disconnect = true,
                    authRejected = true,
                    message = rejectionMessage(error.message),
                )
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun reportResultLocked(context: Context): FlushResult {
        if (UsageAuth.read(context) == null) return FlushResult(reported = true)
        val result = reportLocked(context) ?: return FlushResult(reported = false)
        if (result.authRejected) {
            return FlushResult(reported = false, disconnect = true, message = result.message, authRejected = true)
        }
        val blocked = AccountGuard.shouldDisconnect(result.account.status, result.disconnect)
        return FlushResult(
            reported = true,
            disconnect = blocked,
            message = if (blocked) AccountGuard.message(result.account.status) else "",
            heartbeat = result,
        )
    }

    fun rejectionMessage(detail: String?): String {
        val text = detail?.trim().orEmpty()
        if (text.isBlank() || text == "خطای سرور") return DEFAULT_REJECTION
        return text
    }

    const val DEFAULT_REJECTION = "نشست یا اشتراک شما غیرفعال شده است"
}

/** Outcome of a usage report, including whether the tunnel must be torn down. */
data class FlushResult(
    val reported: Boolean,
    val disconnect: Boolean = false,
    val message: String = "",
    val authRejected: Boolean = false,
    val heartbeat: HeartbeatResult? = null,
)
