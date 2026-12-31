package com.solanvpn.app.vpn

import android.content.Context
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.util.pingRank
import org.json.JSONObject
import java.io.File

/**
 * Temporary session blacklist for servers that failed to connect or failed to pass data.
 * Pure logic with explicit timestamps for deterministic unit testing.
 */
class ServerBlacklist(
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    private val entries = LinkedHashMap<Long, Long>()

    @Synchronized
    fun markBad(serverId: Long, nowMs: Long) {
        if (serverId <= 0L) return
        pruneLocked(nowMs)
        entries[serverId] = nowMs + ttlMs
    }

    @Synchronized
    fun markGood(serverId: Long) {
        if (serverId <= 0L) return
        entries.remove(serverId)
    }

    @Synchronized
    fun isBad(serverId: Long, nowMs: Long): Boolean {
        if (serverId <= 0L) return false
        val expires = entries[serverId] ?: return false
        if (expires <= nowMs) {
            entries.remove(serverId)
            return false
        }
        return true
    }

    @Synchronized
    fun activeIds(nowMs: Long): Set<Long> {
        pruneLocked(nowMs)
        return entries.keys.toSet()
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun toJson(nowMs: Long): JSONObject {
        pruneLocked(nowMs)
        val json = JSONObject()
        for ((id, exp) in entries) {
            json.put(id.toString(), exp)
        }
        return json
    }

    @Synchronized
    fun loadFromJson(json: JSONObject, nowMs: Long) {
        entries.clear()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val id = key.toLongOrNull() ?: continue
            val exp = json.optLong(key, 0L)
            if (exp > nowMs) entries[id] = exp
        }
    }

    private fun pruneLocked(nowMs: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value <= nowMs) it.remove()
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
    }
}

/**
 * Cross-process file-backed store for [ServerBlacklist] shared between :vpn and UI processes.
 */
object ServerBlacklistStore {
    private const val FILE_NAME = "bad-servers.json"

    fun activeIds(context: Context, nowMs: Long = System.currentTimeMillis()): Set<Long> {
        return load(context, nowMs).activeIds(nowMs)
    }

    fun markBad(context: Context, serverId: Long, nowMs: Long = System.currentTimeMillis()) {
        if (serverId <= 0L) return
        val list = load(context, nowMs)
        list.markBad(serverId, nowMs)
        save(context, list, nowMs)
    }

    fun markGood(context: Context, serverId: Long, nowMs: Long = System.currentTimeMillis()) {
        if (serverId <= 0L) return
        val list = load(context, nowMs)
        list.markGood(serverId)
        save(context, list, nowMs)
    }

    private fun load(context: Context, nowMs: Long): ServerBlacklist {
        val list = ServerBlacklist()
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return list
        try {
            list.loadFromJson(JSONObject(file.readText()), nowMs)
        } catch (_: Throwable) {
        }
        return list
    }

    private fun save(context: Context, list: ServerBlacklist, nowMs: Long) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(list.toJson(nowMs).toString())
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) file.writeText(list.toJson(nowMs).toString())
        } catch (_: Throwable) {
        }
    }
}

/**
 * Pure server selection, ranking, fallback, and watchdog policy for Best-Location.
 */
object BestLocationPolicy {
    const val MAX_PROBE_CANDIDATES = 6
    const val MAX_AUTO_ATTEMPTS = 5
    const val PROBE_TIMEOUT_MS = 4_500L
    const val AUTO_CONNECT_TIMEOUT_MS = 12_000L
    const val TUNNEL_VERIFY_TIMEOUT_MS = 3_500L
    const val WATCHDOG_INTERVAL_MS = 45_000L
    const val WATCHDOG_MAX_FAILURES = 2
    const val WATCHDOG_MAX_SWITCHES_PER_HOUR = 3

    val PROBE_URLS = listOf(
        "https://www.gstatic.com/generate_204",
        "http://cp.cloudflare.com/",
    )

    const val MSG_TESTING = "در حال تست واقعی سرورها…"
    const val MSG_VERIFYING = "در حال بررسی عبور دیتا…"
    const val MSG_NEXT_SERVER = "سرور پاسخ نداد، اتصال به سرور بعدی…"
    const val MSG_ALL_FAILED = "هیچ سروری دیتا رد و بدل نکرد. اتصال اینترنت خود را بررسی کنید و دوباره تلاش کنید."
    const val MSG_MANUAL_NO_DATA = "اتصال برقرار شد اما دیتایی عبور نمی‌کند؛ سرور دیگری انتخاب کنید یا بهترین لوکیشن را بزنید"

    /**
     * Picks the top [maxCount] candidates for real Xray outbound delay probing.
     * Excludes [triedIds]. Prefers non-blacklisted servers, falling back to blacklisted ones
     * only if every untried server is currently blacklisted.
     */
    fun selectProbeCandidates(
        servers: List<ServerNode>,
        tcpPings: Map<Long, Int>,
        blacklistedIds: Set<Long>,
        triedIds: Set<Long> = emptySet(),
        maxCount: Int = MAX_PROBE_CANDIDATES,
    ): List<ServerNode> {
        val untried = servers.filter { it.id !in triedIds }
        if (untried.isEmpty()) return emptyList()
        val healthy = untried.filter { it.id !in blacklistedIds }
        val pool = if (healthy.isNotEmpty()) healthy else untried
        return pool.sortedWith(
            compareBy<ServerNode> { pingRank(tcpPings[it.id]) }
                .thenBy { it.name }
                .thenBy { it.id },
        ).take(maxCount.coerceAtLeast(1))
    }

    /**
     * Ranks final connection candidates after running real Xray delay tests on [probeCandidates].
     *
     * 1. Servers whose real delay succeeded (> 0 ms), ordered by lowest real delay first.
     * 2. Remaining untried non-blacklisted servers from [allServers] that were not already
     *    probed and rejected (ordered by TCP ping).
     * 3. If zero servers passed real delay AND zero unprobed servers remain, falls back to
     *    TCP-responding [probeCandidates] so a device where measureOutboundDelay is unavailable
     *    still attempts real tunnel connect + post-connect verification.
     */
    fun rankCandidates(
        probeCandidates: List<ServerNode>,
        realDelays: Map<Long, Long>,
        allServers: List<ServerNode>,
        tcpPings: Map<Long, Int>,
        blacklistedIds: Set<Long>,
        triedIds: Set<Long> = emptySet(),
        maxAttempts: Int = MAX_AUTO_ATTEMPTS,
    ): List<ServerNode> {
        val limit = maxAttempts.coerceAtLeast(1)
        val result = ArrayList<ServerNode>(limit)
        val seen = HashSet<Long>()

        val passed = probeCandidates
            .filter { it.id !in triedIds && (realDelays[it.id] ?: -1L) > 0L }
            .sortedWith(
                compareBy<ServerNode> { realDelays[it.id] ?: Long.MAX_VALUE }
                    .thenBy { it.name }
                    .thenBy { it.id },
            )
        for (node in passed) {
            if (result.size >= limit) return result
            if (seen.add(node.id)) result.add(node)
        }

        val failedProbeIds = probeCandidates
            .filter { (realDelays[it.id] ?: -1L) <= 0L }
            .map { it.id }
            .toSet()

        val unprobed = allServers
            .filter { it.id !in triedIds && it.id !in blacklistedIds && it.id !in seen && it.id !in failedProbeIds }
            .sortedWith(
                compareBy<ServerNode> { pingRank(tcpPings[it.id]) }
                    .thenBy { it.name }
                    .thenBy { it.id },
            )
        for (node in unprobed) {
            if (result.size >= limit) return result
            if (seen.add(node.id)) result.add(node)
        }

        // Last resort: if nothing passed measureOutboundDelay and nothing unprobed remains,
        // still try TCP-responding probe candidates via real tunnel connect + HTTP 204 verify.
        if (result.isEmpty()) {
            val fallback = probeCandidates
                .filter { it.id !in triedIds && it.id !in seen }
                .sortedWith(
                    compareBy<ServerNode> { pingRank(tcpPings[it.id]) }
                        .thenBy { it.name }
                        .thenBy { it.id },
                )
            for (node in fallback) {
                if (result.size >= limit) return result
                if (seen.add(node.id)) result.add(node)
            }
        }
        return result
    }
}

/**
 * Lightweight ongoing tunnel health watchdog for best-location connections.
 * Only probes when connected via best-location, network is available, at least
 * [intervalMs] elapsed, and no incoming bytes were observed since the previous check.
 */
class WatchdogTracker(
    private val intervalMs: Long = BestLocationPolicy.WATCHDOG_INTERVAL_MS,
    private val maxFailures: Int = BestLocationPolicy.WATCHDOG_MAX_FAILURES,
    private val maxSwitchesPerHour: Int = BestLocationPolicy.WATCHDOG_MAX_SWITCHES_PER_HOUR,
) {
    private var lastCheckAt = 0L
    private var lastDownBytes = 0L
    private var consecutiveFailures = 0
    private val switchTimestamps = ArrayDeque<Long>()

    fun reset(nowMs: Long, currentDownBytes: Long = 0L) {
        lastCheckAt = nowMs
        lastDownBytes = currentDownBytes
        consecutiveFailures = 0
    }

    fun shouldProbe(
        nowMs: Long,
        currentDownBytes: Long,
        isAutoSelected: Boolean,
        networkLost: Boolean,
    ): Boolean {
        if (!isAutoSelected || networkLost) return false
        if (lastCheckAt == 0L) {
            lastCheckAt = nowMs
            lastDownBytes = currentDownBytes
            return false
        }
        if (nowMs - lastCheckAt < intervalMs) return false
        lastCheckAt = nowMs
        if (currentDownBytes > lastDownBytes) {
            lastDownBytes = currentDownBytes
            consecutiveFailures = 0
            return false
        }
        return true
    }

    /**
     * Records a watchdog probe result. Returns true if the service should auto-switch
     * to the next best-location server.
     */
    fun recordProbeResult(ok: Boolean, nowMs: Long): Boolean {
        if (ok) {
            consecutiveFailures = 0
            return false
        }
        consecutiveFailures += 1
        if (consecutiveFailures < maxFailures) return false
        val cutoff = nowMs - 3_600_000L
        while (switchTimestamps.isNotEmpty() && switchTimestamps.first() < cutoff) {
            switchTimestamps.removeFirst()
        }
        if (switchTimestamps.size >= maxSwitchesPerHour) {
            return false
        }
        switchTimestamps.addLast(nowMs)
        consecutiveFailures = 0
        return true
    }
}

/** Remembers the last server that passed the post-connect data check, so the next
 * best-location connect can try it first and skip the full probe when it still works. */
object LastGoodServerStore {
    private const val FILE_NAME = "last-good-server"

    fun read(context: Context): Long {
        return try {
            File(context.filesDir, FILE_NAME).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun write(context: Context, serverId: Long) {
        if (serverId <= 0L) return
        try {
            File(context.filesDir, FILE_NAME).writeText(serverId.toString())
        } catch (_: Throwable) {
        }
    }
}

/** Pure timing rules for the fast best-location probe. */
object FastProbePolicy {
    const val LAST_GOOD_TIMEOUT_MS = 2_000L
    const val FIRST_RESULT_GRACE_MS = 1_000L
    const val FAST_ENOUGH_MS = 300L
    const val PROBE_HARD_TIMEOUT_MS = 4_500L

    /**
     * Absolute deadline (same clock as [now]) for collecting parallel probe results.
     * [firstSuccessAt] is when the first successful result arrived, or null if none yet.
     * [bestSuccessMs] is the lowest successful delay so far.
     */
    fun deadline(startedAt: Long, firstSuccessAt: Long?, bestSuccessMs: Long): Long {
        val hard = startedAt + PROBE_HARD_TIMEOUT_MS
        if (firstSuccessAt == null) return hard
        if (bestSuccessMs in 1 until FAST_ENOUGH_MS) return firstSuccessAt
        return minOf(hard, firstSuccessAt + FIRST_RESULT_GRACE_MS)
    }
}
