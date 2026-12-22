package com.solanvpn.app.vpn

import android.content.Context
import org.json.JSONObject
import java.io.File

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

    fun parseDeltas(raw: String): Pair<Long, Long> {
        var up = 0L
        var down = 0L
        raw.split(';').forEach { part ->
            val bits = part.split(',')
            if (bits.size < 3) return@forEach
            val value = bits[2].toLongOrNull() ?: 0L
            if (value <= 0L) return@forEach
            when (bits[1]) {
                "uplink" -> up += value
                "downlink" -> down += value
            }
        }
        return up to down
    }

    @Synchronized
    fun read(context: Context): UsageCounters {
        val file = File(context.filesDir, FILE)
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

    @Synchronized
    fun write(context: Context, counters: UsageCounters) {
        val json = JSONObject()
            .put("lifetimeUp", counters.lifetimeUp)
            .put("lifetimeDown", counters.lifetimeDown)
            .put("reportedUp", counters.reportedUp)
            .put("reportedDown", counters.reportedDown)
            .put("account", counters.account)
            .put("epoch", counters.epoch)
        val file = File(context.filesDir, FILE)
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(json.toString())
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) file.writeText(json.toString())
    }

    @Synchronized
    fun add(context: Context, up: Long, down: Long): UsageCounters {
        val next = read(context).add(up, down)
        write(context, next)
        return next
    }

    @Synchronized
    fun markReported(context: Context, up: Long, down: Long): UsageCounters {
        val next = read(context).markReported(up, down)
        write(context, next)
        return next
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

    @Synchronized
    fun bindAccount(context: Context, account: String, epoch: Long): UsageCounters {
        val next = rebound(read(context), account, epoch)
        write(context, next)
        return next
    }

    @Synchronized
    fun clear(context: Context) {
        write(context, UsageCounters())
        val file = File(context.filesDir, FILE)
        if (file.exists()) file.delete()
    }
}
