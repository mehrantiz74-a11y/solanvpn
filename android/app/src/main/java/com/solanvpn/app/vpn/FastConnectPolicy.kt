package com.solanvpn.app.vpn

import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.util.normalizeCountryCode
import com.solanvpn.app.util.pingRank
import org.json.JSONObject
import java.util.Locale

/**
 * Lightweight protocol + transport signature extractor so the cache can learn which
 * protocol/transport combinations work on a given carrier or Wi-Fi network.
 */
object ProtocolSignature {
    fun of(node: ServerNode): String {
        val proto = normalizeProtocol(node.protocol.ifBlank { schemeOf(node.configUri) })
        val uri = node.configUri.trim()
        if (uri.isEmpty() || uri.startsWith("{")) return proto
        val queryIdx = uri.indexOf('?')
        if (queryIdx < 0) return proto
        val hashIdx = uri.indexOf('#', queryIdx)
        val query = if (hashIdx > queryIdx) uri.substring(queryIdx + 1, hashIdx) else uri.substring(queryIdx + 1)
        var transport = ""
        var security = ""
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq).lowercase(Locale.US)
            val v = part.substring(eq + 1).lowercase(Locale.US)
            when (k) {
                "type", "net" -> if (transport.isEmpty() && v.isNotEmpty()) transport = v
                "security" -> if (security.isEmpty() && v.isNotEmpty()) security = v
            }
        }
        return buildString {
            append(proto)
            if (security.isNotEmpty() && security != "none") {
                append(':')
                append(security)
            }
            if (transport.isNotEmpty()) {
                append(':')
                append(transport)
            }
        }
    }

    fun baseProtocol(signature: String): String = signature.substringBefore(':').ifBlank { "other" }

    private fun schemeOf(uri: String): String {
        val idx = uri.indexOf("://")
        return if (idx > 0) uri.substring(0, idx) else "other"
    }

    private fun normalizeProtocol(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
        "ss", "shadowsocks" -> "shadowsocks"
        "vless" -> "vless"
        "vmess" -> "vmess"
        "trojan" -> "trojan"
        "hysteria", "hysteria2", "hy2" -> "hysteria2"
        "tuic" -> "tuic"
        "wireguard", "wg" -> "wireguard"
        "" -> "other"
        else -> raw.trim().lowercase(Locale.US)
    }
}

/**
 * Geographic proximity tiers for users in Iran.
 * Lower tier = closer / generally lower RTT and more reliable.
 */
object NearbyCountries {
    private val TIER_0 = setOf("TR", "AE", "AM", "AZ", "GE", "OM", "QA", "BH", "KW", "IQ", "KZ", "RU")
    private val TIER_1 = setOf("DE", "NL", "FI", "AT", "CH", "FR", "GB", "SE", "PL", "RO", "BG", "IT", "CZ", "HU", "GR", "CY")
    private val TIER_2 = setOf("NO", "DK", "BE", "ES", "PT", "IE", "UA", "MD", "RS", "HR", "SK", "SI", "LT", "LV", "EE", "IN", "SG")

    fun tier(countryCode: String): Int {
        val cc = normalizeCountryCode(countryCode)
        return when {
            cc in TIER_0 -> 0
            cc in TIER_1 -> 1
            cc in TIER_2 -> 2
            else -> 3
        }
    }
}

data class CachedProbeEntry(
    val serverId: Long,
    val realDelayMs: Long = -1L,
    val tcpPingMs: Int = -1,
    val verifiedAtMs: Long = 0L,
    val tcpAtMs: Long = 0L,
)

data class ProtocolStats(
    val successCount: Int = 0,
    val failCount: Int = 0,
    val avgDelayMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
) {
    fun score(): Double {
        val total = successCount + failCount
        if (total <= 0) return 0.0
        val ratio = successCount.toDouble() / total.toDouble()
        val speedBonus = if (avgDelayMs > 0L) (1000.0 / (avgDelayMs.coerceAtLeast(50L).toDouble())) else 0.0
        return ratio * 10.0 + speedBonus
    }
}

/**
 * Network-scoped 30-minute cache of server probe results, TCP pings, last-good servers,
 * and protocol success stats. Pure Kotlin with explicit timestamps for deterministic unit tests.
 */
class ServerProbeCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxNetworks: Int = MAX_NETWORKS,
) {
    private class NetworkBucket(
        var updatedAtMs: Long = 0L,
        var lastGoodServerId: Long = 0L,
        var lastGoodAtMs: Long = 0L,
        var lastBgScanAtMs: Long = 0L,
        val entries: LinkedHashMap<Long, CachedProbeEntry> = LinkedHashMap(),
        val protocols: LinkedHashMap<String, ProtocolStats> = LinkedHashMap(),
    )

    private val buckets = LinkedHashMap<String, NetworkBucket>()

    @Synchronized
    fun recordRealResult(
        networkKey: String,
        serverId: Long,
        protocolSig: String,
        delayMs: Long,
        nowMs: Long,
    ) {
        if (serverId <= 0L) return
        val bucket = bucketForLocked(networkKey, nowMs)
        val prev = bucket.entries[serverId]
        bucket.entries[serverId] = CachedProbeEntry(
            serverId = serverId,
            realDelayMs = if (delayMs > 0L) delayMs else -1L,
            tcpPingMs = prev?.tcpPingMs ?: -1,
            verifiedAtMs = nowMs,
            tcpAtMs = prev?.tcpAtMs ?: 0L,
        )
        if (protocolSig.isNotBlank()) {
            updateProtocolLocked(bucket, protocolSig, delayMs, nowMs)
            val base = ProtocolSignature.baseProtocol(protocolSig)
            if (base != protocolSig) {
                updateProtocolLocked(bucket, base, delayMs, nowMs)
            }
        }
        if (delayMs > 0L) {
            val currentGood = bucket.entries[bucket.lastGoodServerId]
            val currentGoodFresh = currentGood != null &&
                currentGood.realDelayMs > 0L &&
                (nowMs - currentGood.verifiedAtMs) < ttlMs
            if (!currentGoodFresh || delayMs < currentGood!!.realDelayMs) {
                bucket.lastGoodServerId = serverId
                bucket.lastGoodAtMs = nowMs
            }
        } else if (bucket.lastGoodServerId == serverId) {
            bucket.lastGoodServerId = 0L
            bucket.lastGoodAtMs = 0L
        }
    }

    @Synchronized
    fun recordLastGood(
        networkKey: String,
        serverId: Long,
        protocolSig: String,
        delayMs: Long,
        nowMs: Long,
    ) {
        if (serverId <= 0L) return
        val bucket = bucketForLocked(networkKey, nowMs)
        val prev = bucket.entries[serverId]
        val effectiveDelay = when {
            delayMs > 0L -> delayMs
            prev != null && prev.realDelayMs > 0L && (nowMs - prev.verifiedAtMs) < ttlMs -> prev.realDelayMs
            else -> 150L
        }
        bucket.entries[serverId] = CachedProbeEntry(
            serverId = serverId,
            realDelayMs = effectiveDelay,
            tcpPingMs = prev?.tcpPingMs ?: -1,
            verifiedAtMs = nowMs,
            tcpAtMs = prev?.tcpAtMs ?: 0L,
        )
        bucket.lastGoodServerId = serverId
        bucket.lastGoodAtMs = nowMs
        if (protocolSig.isNotBlank()) {
            updateProtocolLocked(bucket, protocolSig, effectiveDelay, nowMs)
            val base = ProtocolSignature.baseProtocol(protocolSig)
            if (base != protocolSig) updateProtocolLocked(bucket, base, effectiveDelay, nowMs)
        }
    }

    @Synchronized
    fun recordTcpPings(networkKey: String, pings: Map<Long, Int>, nowMs: Long) {
        if (pings.isEmpty()) return
        val bucket = bucketForLocked(networkKey, nowMs)
        for ((id, ms) in pings) {
            if (id <= 0L) continue
            val prev = bucket.entries[id]
            bucket.entries[id] = CachedProbeEntry(
                serverId = id,
                realDelayMs = prev?.realDelayMs ?: -1L,
                tcpPingMs = ms,
                verifiedAtMs = prev?.verifiedAtMs ?: 0L,
                tcpAtMs = nowMs,
            )
        }
    }

    @Synchronized
    fun invalidateServer(networkKey: String, serverId: Long, nowMs: Long) {
        val bucket = buckets[cleanKey(networkKey)] ?: return
        bucket.entries.remove(serverId)
        if (bucket.lastGoodServerId == serverId) {
            bucket.lastGoodServerId = 0L
            bucket.lastGoodAtMs = 0L
        }
        bucket.updatedAtMs = nowMs
    }

    @Synchronized
    fun markBgScanDone(networkKey: String, nowMs: Long) {
        val bucket = bucketForLocked(networkKey, nowMs)
        bucket.lastBgScanAtMs = nowMs
    }

    @Synchronized
    fun hasRecentBgScan(networkKey: String, nowMs: Long): Boolean {
        val bucket = buckets[cleanKey(networkKey)] ?: return false
        return bucket.lastBgScanAtMs > 0L && (nowMs - bucket.lastBgScanAtMs) < ttlMs
    }

    @Synchronized
    fun lastGoodId(networkKey: String, nowMs: Long): Long {
        val bucket = buckets[cleanKey(networkKey)] ?: return 0L
        if (bucket.lastGoodServerId <= 0L) return 0L
        if (nowMs - bucket.lastGoodAtMs >= ttlMs) return 0L
        return bucket.lastGoodServerId
    }

    @Synchronized
    fun freshRealDelays(networkKey: String, nowMs: Long): Map<Long, Long> {
        val bucket = buckets[cleanKey(networkKey)] ?: return emptyMap()
        val out = LinkedHashMap<Long, Long>()
        for ((id, e) in bucket.entries) {
            if (e.realDelayMs > 0L && e.verifiedAtMs > 0L && (nowMs - e.verifiedAtMs) < ttlMs) {
                out[id] = e.realDelayMs
            }
        }
        return out
    }

    @Synchronized
    fun freshFailedIds(networkKey: String, nowMs: Long): Set<Long> {
        val bucket = buckets[cleanKey(networkKey)] ?: return emptySet()
        val out = HashSet<Long>()
        for ((id, e) in bucket.entries) {
            if (e.realDelayMs <= 0L && e.verifiedAtMs > 0L && (nowMs - e.verifiedAtMs) < FAIL_TTL_MS) {
                out.add(id)
            }
        }
        return out
    }

    @Synchronized
    fun freshTcpPings(networkKey: String, nowMs: Long): Map<Long, Int> {
        val bucket = buckets[cleanKey(networkKey)] ?: return emptyMap()
        val out = LinkedHashMap<Long, Int>()
        for ((id, e) in bucket.entries) {
            if (e.tcpAtMs > 0L && (nowMs - e.tcpAtMs) < ttlMs) {
                out[id] = e.tcpPingMs
            }
        }
        return out
    }

    @Synchronized
    fun workedProtocols(networkKey: String, nowMs: Long): Set<String> {
        val bucket = buckets[cleanKey(networkKey)] ?: return emptySet()
        val out = HashSet<String>()
        for ((proto, stats) in bucket.protocols) {
            if (stats.successCount > 0 && (nowMs - stats.lastSuccessAtMs) < ttlMs) {
                out.add(proto)
            }
        }
        return out
    }

    @Synchronized
    fun protocolScore(networkKey: String, protocolSig: String, nowMs: Long): Double {
        val bucket = buckets[cleanKey(networkKey)] ?: return 0.0
        val exact = bucket.protocols[protocolSig]
        if (exact != null && exact.successCount > 0 && (nowMs - exact.lastSuccessAtMs) < ttlMs) {
            return exact.score()
        }
        val base = bucket.protocols[ProtocolSignature.baseProtocol(protocolSig)]
        if (base != null && base.successCount > 0 && (nowMs - base.lastSuccessAtMs) < ttlMs) {
            return base.score() * 0.8
        }
        return 0.0
    }

    @Synchronized
    fun toJson(nowMs: Long): JSONObject {
        pruneLocked(nowMs)
        val root = JSONObject()
        val nets = JSONObject()
        for ((key, bucket) in buckets) {
            val b = JSONObject()
            b.put("updatedAtMs", bucket.updatedAtMs)
            b.put("lastGoodServerId", bucket.lastGoodServerId)
            b.put("lastGoodAtMs", bucket.lastGoodAtMs)
            b.put("lastBgScanAtMs", bucket.lastBgScanAtMs)
            val entriesObj = JSONObject()
            for ((id, e) in bucket.entries) {
                entriesObj.put(
                    id.toString(),
                    JSONObject()
                        .put("r", e.realDelayMs)
                        .put("t", e.tcpPingMs)
                        .put("va", e.verifiedAtMs)
                        .put("ta", e.tcpAtMs),
                )
            }
            b.put("entries", entriesObj)
            val protosObj = JSONObject()
            for ((p, s) in bucket.protocols) {
                protosObj.put(
                    p,
                    JSONObject()
                        .put("ok", s.successCount)
                        .put("fail", s.failCount)
                        .put("avg", s.avgDelayMs)
                        .put("at", s.lastSuccessAtMs),
                )
            }
            b.put("protocols", protosObj)
            nets.put(key, b)
        }
        root.put("v", 1)
        root.put("nets", nets)
        return root
    }

    @Synchronized
    fun loadFromJson(json: JSONObject, nowMs: Long) {
        buckets.clear()
        val nets = json.optJSONObject("nets") ?: return
        val keys = nets.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val b = nets.optJSONObject(key) ?: continue
            val updatedAt = b.optLong("updatedAtMs", 0L)
            if (updatedAt > 0L && (nowMs - updatedAt) >= ttlMs) continue
            val bucket = NetworkBucket(
                updatedAtMs = updatedAt,
                lastGoodServerId = b.optLong("lastGoodServerId", 0L),
                lastGoodAtMs = b.optLong("lastGoodAtMs", 0L),
                lastBgScanAtMs = b.optLong("lastBgScanAtMs", 0L),
            )
            val entriesObj = b.optJSONObject("entries")
            if (entriesObj != null) {
                val eKeys = entriesObj.keys()
                while (eKeys.hasNext()) {
                    val idStr = eKeys.next()
                    val id = idStr.toLongOrNull() ?: continue
                    val eo = entriesObj.optJSONObject(idStr) ?: continue
                    val va = eo.optLong("va", 0L)
                    val ta = eo.optLong("ta", 0L)
                    val vFresh = va > 0L && (nowMs - va) < ttlMs
                    val tFresh = ta > 0L && (nowMs - ta) < ttlMs
                    if (!vFresh && !tFresh) continue
                    bucket.entries[id] = CachedProbeEntry(
                        serverId = id,
                        realDelayMs = if (vFresh) eo.optLong("r", -1L) else -1L,
                        tcpPingMs = if (tFresh) eo.optInt("t", -1) else -1,
                        verifiedAtMs = if (vFresh) va else 0L,
                        tcpAtMs = if (tFresh) ta else 0L,
                    )
                }
            }
            val protosObj = b.optJSONObject("protocols")
            if (protosObj != null) {
                val pKeys = protosObj.keys()
                while (pKeys.hasNext()) {
                    val p = pKeys.next()
                    val po = protosObj.optJSONObject(p) ?: continue
                    val at = po.optLong("at", 0L)
                    if (at > 0L && (nowMs - at) >= ttlMs) continue
                    bucket.protocols[p] = ProtocolStats(
                        successCount = po.optInt("ok", 0),
                        failCount = po.optInt("fail", 0),
                        avgDelayMs = po.optLong("avg", 0L),
                        lastSuccessAtMs = at,
                    )
                }
            }
            buckets[key] = bucket
        }
        pruneLocked(nowMs)
    }

    private fun updateProtocolLocked(bucket: NetworkBucket, proto: String, delayMs: Long, nowMs: Long) {
        val prev = bucket.protocols[proto] ?: ProtocolStats()
        if (delayMs > 0L) {
            val nextCount = (prev.successCount + 1).coerceAtMost(500)
            val nextAvg = if (prev.avgDelayMs <= 0L) delayMs else ((prev.avgDelayMs * 3L + delayMs) / 4L)
            bucket.protocols[proto] = prev.copy(
                successCount = nextCount,
                avgDelayMs = nextAvg,
                lastSuccessAtMs = nowMs,
            )
        } else {
            bucket.protocols[proto] = prev.copy(
                failCount = (prev.failCount + 1).coerceAtMost(500),
            )
        }
    }

    private fun bucketForLocked(networkKey: String, nowMs: Long): NetworkBucket {
        val key = cleanKey(networkKey)
        val bucket = buckets.getOrPut(key) { NetworkBucket(updatedAtMs = nowMs) }
        bucket.updatedAtMs = nowMs
        if (buckets.size > maxNetworks) {
            pruneLocked(nowMs)
        }
        return bucket
    }

    private fun pruneLocked(nowMs: Long) {
        val it = buckets.entries.iterator()
        while (it.hasNext()) {
            val (_, b) = it.next()
            if (b.updatedAtMs > 0L && (nowMs - b.updatedAtMs) >= ttlMs) {
                it.remove()
            }
        }
        while (buckets.size > maxNetworks) {
            val oldest = buckets.entries.minByOrNull { it.value.updatedAtMs }?.key ?: break
            buckets.remove(oldest)
        }
    }

    private fun cleanKey(raw: String): String = raw.trim().ifBlank { "default" }

    companion object {
        const val DEFAULT_TTL_MS = 30 * 60 * 1000L
        const val FAIL_TTL_MS = 5 * 60 * 1000L
        const val MAX_NETWORKS = 6
    }
}

/**
 * Pure selection, ordering, and seamless-upgrade policy for fast auto-connect and instant manual connect.
 */
object FastConnectPolicy {
    const val FIRST_WAVE_SIZE = 16
    const val SECOND_WAVE_SIZE = 16
    const val FIRST_WAVE_TIMEOUT_MS = 3_500L
    const val WAVE_SETTLE_WINDOW_MS = 450L

    /**
     * Ranks wave winners strictly by lowest real-data delay first (id tie-breaker).
     */
    fun rankWaveWinners(winners: List<Pair<ServerNode, Long>>): List<Pair<ServerNode, Long>> {
        return winners
            .filter { it.second > 0L }
            .sortedWith(compareBy<Pair<ServerNode, Long>> { it.second }.thenBy { it.first.id })
    }
    const val TCP_SWEEP_CONCURRENCY = 48
    const val TCP_SWEEP_TIMEOUT_MS = 900
    const val TCP_SWEEP_DEADLINE_MS = 1_500L
    const val TCP_SWEEP_ENOUGH_HITS = 32
    const val BG_SCAN_BATCH_SIZE = 40
    const val BG_SCAN_CONCURRENCY = 10
    const val BG_SCAN_START_DELAY_MS = 1_500L
    const val BG_SCAN_TIMEOUT_MS = 12_000L
    const val UPGRADE_MIN_RATIO = 0.65
    const val UPGRADE_MIN_DIFF_MS = 120L
    const val UPGRADE_UNKNOWN_CURRENT_MAX_MS = 600L

    /**
     * Returns the best warm-cached real-data-verified server (< 30 min old) for near-instant reconnect.
     * Prefers the network's lastGood server if it is still fresh and not blacklisted; otherwise returns
     * the lowest real-delay cached server.
     */
    fun pickWarmCachedWinner(
        servers: List<ServerNode>,
        cache: ServerProbeCache,
        networkKey: String,
        blacklistedIds: Set<Long>,
        nowMs: Long,
        triedIds: Set<Long> = emptySet(),
    ): Pair<ServerNode, Long>? {
        val byId = servers.associateBy { it.id }
        val realDelays = cache.freshRealDelays(networkKey, nowMs)
        if (realDelays.isEmpty()) return null

        val lastGoodId = cache.lastGoodId(networkKey, nowMs)
        // Always pick the lowest real-delay fresh cached server; use lastGoodId only as tie-breaker.
        val best = servers
            .asSequence()
            .filter { it.id !in blacklistedIds && it.id !in triedIds }
            .mapNotNull { node ->
                val delay = realDelays[node.id]
                if (delay != null && delay > 0L) node to delay else null
            }
            .minWithOrNull(
                compareBy<Pair<ServerNode, Long>> { it.second }
                    .thenBy { if (it.first.id == lastGoodId) 0 else 1 }
                    .thenBy { it.first.id },
            )
        return best
    }

    /**
     * Orders and selects the next high-concurrency probe wave.
     * Priority order:
     * 1. Cached real-data-verified servers (lowest delay first)
     * 2. Protocols that worked on this network (with fresh TCP ping & nearby countries first)
     * 3. Nearby countries with protocol diversity (round-robin across protocol signatures so a
     *    single blocked protocol cannot occupy the entire wave)
     */
    fun selectProbeWave(
        servers: List<ServerNode>,
        cache: ServerProbeCache,
        networkKey: String,
        blacklistedIds: Set<Long>,
        triedIds: Set<Long> = emptySet(),
        nowMs: Long,
        extraTcpPings: Map<Long, Int> = emptyMap(),
        waveSize: Int = FIRST_WAVE_SIZE,
    ): List<ServerNode> {
        val limit = waveSize.coerceAtLeast(1)
        val untried = servers.filter { it.id !in triedIds }
        if (untried.isEmpty()) return emptyList()

        val recentFailed = cache.freshFailedIds(networkKey, nowMs)
        val healthy = untried.filter { it.id !in blacklistedIds && it.id !in recentFailed }
        val pool = when {
            healthy.isNotEmpty() -> healthy
            untried.any { it.id !in blacklistedIds } -> untried.filter { it.id !in blacklistedIds }
            else -> untried
        }

        val realDelays = cache.freshRealDelays(networkKey, nowMs)
        val cachedTcp = cache.freshTcpPings(networkKey, nowMs)
        val tcpPings = if (extraTcpPings.isEmpty()) cachedTcp else cachedTcp + extraTcpPings
        val workedProtos = cache.workedProtocols(networkKey, nowMs)
        val lastGoodId = cache.lastGoodId(networkKey, nowMs)

        val protoById = HashMap<Long, String>(pool.size)
        for (node in pool) {
            protoById[node.id] = ProtocolSignature.of(node)
        }

        val baseSorted = pool.sortedWith(
            compareBy<ServerNode> { if ((realDelays[it.id] ?: -1L) > 0L) 0 else 1 }
                .thenBy { realDelays[it.id]?.takeIf { d -> d > 0L } ?: Long.MAX_VALUE }
                .thenBy { if ((tcpPings[it.id] ?: -1) > 0) 0 else 1 }
                .thenBy { pingRank(tcpPings[it.id]) }
                .thenBy { if (it.id == lastGoodId) 0 else 1 }
                .thenBy {
                    val sig = protoById[it.id].orEmpty()
                    val base = ProtocolSignature.baseProtocol(sig)
                    if (sig in workedProtos || base in workedProtos) 0 else 1
                }
                .thenByDescending { cache.protocolScore(networkKey, protoById[it.id].orEmpty(), nowMs) }
                .thenBy { NearbyCountries.tier(it.countryCode) }
                .thenBy { it.id },
        )

        if (baseSorted.size <= limit) return baseSorted

        // Diversify across protocol signatures & countries while preserving lowest-ping measured candidates.
        val selected = ArrayList<ServerNode>(limit)
        val pickedIds = HashSet<Long>(limit)

        // First take up to 4 cached real-verified or lowest measured-ping servers directly.
        for (node in baseSorted) {
            if (selected.size >= minOf(4, limit)) break
            val hasMeasured = (realDelays[node.id] ?: -1L) > 0L || (tcpPings[node.id] ?: -1) > 0
            if (hasMeasured && pickedIds.add(node.id)) {
                selected.add(node)
            }
        }

        // Round-robin across protocol groups so multiple protocols are tested in parallel.
        val byProto = LinkedHashMap<String, ArrayDeque<ServerNode>>()
        for (node in baseSorted) {
            if (node.id in pickedIds) continue
            val sig = protoById[node.id].orEmpty()
            byProto.getOrPut(sig) { ArrayDeque() }.addLast(node)
        }
        val usedCountries = HashSet<String>()
        // Pass 1: prefer distinct countries per protocol round-robin
        var progressed = true
        while (selected.size < limit && progressed) {
            progressed = false
            for (queue in byProto.values) {
                if (selected.size >= limit) break
                val idx = queue.indexOfFirst { normalizeCountryCode(it.countryCode) !in usedCountries }
                val candidate = if (idx >= 0) {
                    val list = queue.toMutableList()
                    val item = list.removeAt(idx)
                    queue.clear()
                    queue.addAll(list)
                    item
                } else {
                    queue.removeFirstOrNull()
                }
                if (candidate != null && pickedIds.add(candidate.id)) {
                    usedCountries.add(normalizeCountryCode(candidate.countryCode))
                    selected.add(candidate)
                    progressed = true
                }
            }
        }
        return selected
    }

    /**
     * Selects candidates for background optimization while connected.
     * Excludes already-freshly-verified servers so background probing expands coverage.
     */
    fun selectBgCandidates(
        servers: List<ServerNode>,
        cache: ServerProbeCache,
        networkKey: String,
        blacklistedIds: Set<Long>,
        excludeIds: Set<Long>,
        nowMs: Long,
        limit: Int = BG_SCAN_BATCH_SIZE,
    ): List<ServerNode> {
        val freshReal = cache.freshRealDelays(networkKey, nowMs).keys
        val skip = excludeIds + freshReal
        return selectProbeWave(
            servers = servers,
            cache = cache,
            networkKey = networkKey,
            blacklistedIds = blacklistedIds,
            triedIds = skip,
            nowMs = nowMs,
            waveSize = limit,
        )
    }

    /**
     * Decides whether a background-discovered server is significantly better than the current server
     * to justify a one-time seamless upgrade.
     */
    fun shouldUpgrade(
        currentServerId: Long,
        currentDelayMs: Long,
        candidateServerId: Long,
        candidateDelayMs: Long,
    ): Boolean {
        if (candidateServerId <= 0L || candidateServerId == currentServerId) return false
        if (candidateDelayMs <= 0L) return false
        if (currentDelayMs <= 0L) {
            return candidateDelayMs <= UPGRADE_UNKNOWN_CURRENT_MAX_MS
        }
        val diff = currentDelayMs - candidateDelayMs
        if (diff < UPGRADE_MIN_DIFF_MS) return false
        return candidateDelayMs.toDouble() <= currentDelayMs.toDouble() * UPGRADE_MIN_RATIO
    }

    /**
     * For manual country selection after a ping test: picks the best already-tested server
     * so manual connect is INSTANT without re-probing.
     * Returns null if no server in [group] has a positive UI ping or fresh cached result.
     */
    fun pickInstantManualServer(
        group: List<ServerNode>,
        uiPings: Map<Long, Int>,
        cache: ServerProbeCache,
        networkKey: String,
        blacklistedIds: Set<Long>,
        nowMs: Long,
    ): ServerNode? {
        if (group.isEmpty()) return null
        val realDelays = cache.freshRealDelays(networkKey, nowMs)
        val cachedTcp = cache.freshTcpPings(networkKey, nowMs)

        // 1. Prefer a non-blacklisted server with a positive UI ping (exact result the user just saw)
        //    breaking ties by fresh real delay if available.
        val healthyGroup = group.filter { it.id !in blacklistedIds }.ifEmpty { group }

        val uiResponding = healthyGroup.filter { (uiPings[it.id] ?: -1) >= 0 }
        if (uiResponding.isNotEmpty()) {
            return uiResponding.minWithOrNull(
                compareBy<ServerNode> { if ((realDelays[it.id] ?: -1L) > 0L) 0 else 1 }
                    .thenBy { realDelays[it.id]?.takeIf { d -> d > 0L } ?: Long.MAX_VALUE }
                    .thenBy { uiPings[it.id] ?: Int.MAX_VALUE }
                    .thenBy { it.id },
            )
        }

        // 2. Otherwise check fresh real-delay cached winners in this country.
        val cachedReal = healthyGroup.filter { (realDelays[it.id] ?: -1L) > 0L }
        if (cachedReal.isNotEmpty()) {
            return cachedReal.minWithOrNull(compareBy<ServerNode> { realDelays[it.id] ?: Long.MAX_VALUE }.thenBy { it.id })
        }

        // 3. Otherwise check fresh cached TCP pings in this country.
        val cachedTcpResponding = healthyGroup.filter { (cachedTcp[it.id] ?: -1) >= 0 }
        if (cachedTcpResponding.isNotEmpty()) {
            return cachedTcpResponding.minWithOrNull(compareBy<ServerNode> { cachedTcp[it.id] ?: Int.MAX_VALUE }.thenBy { it.id })
        }

        return null
    }
}
