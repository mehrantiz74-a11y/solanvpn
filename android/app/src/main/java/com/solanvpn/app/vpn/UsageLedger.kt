package com.solanvpn.app.vpn

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Monotonic traffic ledger. Xray queryStats resets counters, so each poll is a
 * delta. Lifetime totals only move forward. A failed server report leaves the
 * unflushed gap in place so the next successful report still carries those bytes.
 */
data class UsageCounters(
    val lifetimeUp: Long = 0L,
    val lifetimeDown: Long = 0L,
    val reportedUp: Long = 0L,
    val reportedDown: Long = 0L,
    val account: String = "",
    val epoch: Long = 0L,
) {
    val lifetimeTotal: Long get() = lifetimeUp + lifetimeDown
    val reportedTotal: Long get() = reportedUp + reportedDown

    fun unflushed(): Long {
        val up = (lifetimeUp - reportedUp).coerceAtLeast(0L)
        val down = (lifetimeDown - reportedDown).coerceAtLeast(0L)
        return up + down
    }

    fun add(up: Long, down: Long): UsageCounters {
        return copy(
            lifetimeUp = lifetimeUp + up.coerceAtLeast(0L),
            lifetimeDown = lifetimeDown + down.coerceAtLeast(0L),
        )
    }

    fun markReported(up: Long, down: Long): UsageCounters {
        return copy(
            reportedUp = maxOf(reportedUp, up.coerceAtLeast(0L)).coerceAtMost(lifetimeUp),
            reportedDown = maxOf(reportedDown, down.coerceAtLeast(0L)).coerceAtMost(lifetimeDown),
        )
    }
}

object UsageLedger {
    private const val FILE = "usage-ledger.json"
    private const val LOCK = "usage-ledger.lock"

    /** Outbound tag of proxied traffic in XrayConfig ("direct", "block", "dns-out" are excluded). */
    const val PROXY_TAG = "proxy"

    /** Nesting depth of the cross-process lock on the current thread (re-entrant calls). */
    private val depth = ThreadLocal<Int>()

    fun parseDeltas(raw: String): Pair<Long, Long> {
        var up = 0L
        var down = 0L
        raw.split(';').forEach { part ->
            val bits = part.split(',')
            if (bits.size < 3) return@forEach
            // Only proxied traffic counts against the user's quota. In split routing
            // ("sanctioned sites only") the "direct" outbound carries ordinary traffic
            // that never went through the VPN, and "block"/"dns-out" are not usage.
            if (!bits[0].trim().equals(PROXY_TAG, ignoreCase = true)) return@forEach
            val value = bits[2].toLongOrNull() ?: 0L
            if (value <= 0L) return@forEach
            when (bits[1]) {
                "uplink" -> up += value
                "downlink" -> down += value
            }
        }
        return up to down
    }

    /**
     * Serializes ledger access both between threads (@Synchronized) and between the
     * UI process and the :vpn process (FileLock on a sibling lock file). Re-entrant
     * on the same thread so add() can call read()/write() without
     * OverlappingFileLockException.
     */
    @Synchronized
    private fun <T> locked(dir: File, block: () -> T): T {
        val current = depth.get() ?: 0
        if (current > 0) {
            depth.set(current + 1)
            try {
                return block()
            } finally {
                depth.set(current)
            }
        }
        depth.set(1)
        try {
            val lockFile = File(dir, LOCK)
            return try {
                RandomAccessFile(lockFile, "rw").use { handle ->
                    handle.channel.lock().use { block() }
                }
            } catch (_: java.nio.channels.OverlappingFileLockException) {
                block()
            } catch (_: java.io.IOException) {
                // Lock file unavailable: still run, the in-process monitor is held.
                block()
            }
        } finally {
            depth.set(0)
        }
    }

    fun readFrom(dir: File): UsageCounters {
        val file = File(dir, FILE)
        if (!file.exists()) return UsageCounters()
        return try {
            val json = JSONObject(file.readText())
            UsageCounters(
                lifetimeUp = json.optLong("lifetimeUp"),
                lifetimeDown = json.optLong("lifetimeDown"),
                reportedUp = json.optLong("reportedUp"),
                reportedDown = json.optLong("reportedDown"),
                account = json.optString("account"),
                epoch = json.optLong("epoch"),
            )
        } catch (_: Throwable) {
            UsageCounters()
        }
    }

    /**
     * Atomic replace: write + fsync the temp file, then rename it over the target.
     * On Android/Linux rename() replaces an existing file in the same directory
     * atomically, so the old file is never deleted first and a crash can never
     * leave the ledger missing.
     */
    fun writeTo(dir: File, counters: UsageCounters) {
        val json = JSONObject()
            .put("lifetimeUp", counters.lifetimeUp)
            .put("lifetimeDown", counters.lifetimeDown)
            .put("reportedUp", counters.reportedUp)
            .put("reportedDown", counters.reportedDown)
            .put("account", counters.account)
            .put("epoch", counters.epoch)
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val file = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            // Extremely rare fallback: overwrite in place, then drop the temp file.
            FileOutputStream(file).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            tmp.delete()
        }
    }

    fun read(context: Context): UsageCounters = locked(context.filesDir) { readFrom(context.filesDir) }

    fun write(context: Context, counters: UsageCounters) = locked(context.filesDir) { writeTo(context.filesDir, counters) }

    fun add(context: Context, up: Long, down: Long): UsageCounters = locked(context.filesDir) {
        val next = readFrom(context.filesDir).add(up, down)
        writeTo(context.filesDir, next)
        next
    }

    fun markReported(context: Context, up: Long, down: Long): UsageCounters = locked(context.filesDir) {
        val next = readFrom(context.filesDir).markReported(up, down)
        writeTo(context.filesDir, next)
        next
    }

    fun rebound(current: UsageCounters, account: String, epoch: Long): UsageCounters {
        val cleanAccount = account.trim()
        if (cleanAccount.isBlank()) return current
        val switched = current.account.isNotBlank() && current.account != cleanAccount
        val reset = epoch > current.epoch && current.epoch >= 0L && current.account.isNotBlank()
        if (switched || reset) {
            return UsageCounters(account = cleanAccount, epoch = epoch.coerceAtLeast(0L))
        }
        return current.copy(account = cleanAccount, epoch = maxOf(current.epoch, epoch.coerceAtLeast(0L)))
    }

    fun bindAccount(context: Context, account: String, epoch: Long): UsageCounters = locked(context.filesDir) {
        val next = rebound(readFrom(context.filesDir), account, epoch)
        writeTo(context.filesDir, next)
        next
    }

    fun clear(context: Context) = locked(context.filesDir) {
        val file = File(context.filesDir, FILE)
        if (file.exists()) file.delete()
        File(context.filesDir, "$FILE.tmp").delete()
        Unit
    }
}
