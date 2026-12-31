package com.solanvpn.app

import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.vpn.FastConnectPolicy
import com.solanvpn.app.vpn.NearbyCountries
import com.solanvpn.app.vpn.ProtocolSignature
import com.solanvpn.app.vpn.ServerProbeCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastConnectPolicyTest {

    private fun node(
        id: Long,
        country: String = "DE",
        protocol: String = "vless",
        uri: String? = null,
    ): ServerNode = ServerNode(
        id = id,
        name = "$country-$id",
        countryCode = country,
        countryName = country,
        operatorTag = "",
        dedicated = false,
        ai = false,
        recommended = false,
        configUri = uri ?: "$protocol://11111111-1111-1111-1111-111111111111@s$id.example.com:443?security=tls&type=ws#s$id",
        host = "s$id.example.com",
        port = 443,
        maskedIp = "1.2.3.$id",
        protocol = protocol,
    )

    @Test
    fun protocolSignatureExtractsTransportAndSecurity() {
        val reality = node(1, uri = "vless://uuid@h:443?security=reality&type=tcp&pbk=abc#r")
        val ws = node(2, uri = "vless://uuid@h:443?security=tls&type=ws#w")
        val grpc = node(3, uri = "vless://uuid@h:443?security=tls&type=grpc#g")
        val ss = node(4, protocol = "ss", uri = "ss://YWVzLTI1Ni1nY206cGFzcw@h:8388#ss")
        val trojan = node(5, protocol = "trojan", uri = "trojan://pass@h:443?security=tls&type=tcp#t")

        assertEquals("vless:reality:tcp", ProtocolSignature.of(reality))
        assertEquals("vless:tls:ws", ProtocolSignature.of(ws))
        assertEquals("vless:tls:grpc", ProtocolSignature.of(grpc))
        assertEquals("shadowsocks", ProtocolSignature.of(ss))
        assertEquals("trojan:tls:tcp", ProtocolSignature.of(trojan))
        assertEquals("vless", ProtocolSignature.baseProtocol("vless:reality:tcp"))
    }

    @Test
    fun nearbyCountriesRanksIranProximityCorrectly() {
        assertEquals(0, NearbyCountries.tier("TR"))
        assertEquals(0, NearbyCountries.tier("AE"))
        assertEquals(1, NearbyCountries.tier("DE"))
        assertEquals(1, NearbyCountries.tier("NL"))
        assertEquals(1, NearbyCountries.tier("UK"))
        assertEquals(2, NearbyCountries.tier("NO"))
        assertEquals(3, NearbyCountries.tier("US"))
        assertEquals(3, NearbyCountries.tier("AU"))
    }

    @Test
    fun probeCacheScopedByNetworkAndExpiresAfter30Minutes() {
        val ttl = 30 * 60 * 1000L
        val cache = ServerProbeCache(ttlMs = ttl)
        val t0 = 1_000_000L

        cache.recordRealResult("cell:43211:mci", 10L, "vless:tls:grpc", 180L, t0)
        cache.recordRealResult("wifi:home", 20L, "trojan:tls:tcp", 120L, t0)

        // Network isolation
        assertEquals(10L, cache.lastGoodId("cell:43211:mci", t0 + 1000L))
        assertEquals(20L, cache.lastGoodId("wifi:home", t0 + 1000L))
        assertEquals(0L, cache.lastGoodId("cell:43235:irancell", t0 + 1000L))
        assertTrue("vless:tls:grpc" in cache.workedProtocols("cell:43211:mci", t0 + 1000L))
        assertFalse("vless:tls:grpc" in cache.workedProtocols("wifi:home", t0 + 1000L))

        // Still fresh at 29m59s
        assertEquals(180L, cache.freshRealDelays("cell:43211:mci", t0 + ttl - 1000L)[10L])
        // Expired at 30m
        assertTrue(cache.freshRealDelays("cell:43211:mci", t0 + ttl).isEmpty())
        assertEquals(0L, cache.lastGoodId("cell:43211:mci", t0 + ttl))

        // Invalidate clears lastGood & entry
        cache.invalidateServer("wifi:home", 20L, t0 + 5000L)
        assertEquals(0L, cache.lastGoodId("wifi:home", t0 + 6000L))
        assertTrue(cache.freshRealDelays("wifi:home", t0 + 6000L).isEmpty())
    }

    @Test
    fun probeCacheJsonRoundTripPreservesFreshAndDropsExpired() {
        val ttl = 30 * 60 * 1000L
        val cache = ServerProbeCache(ttlMs = ttl)
        val t0 = 10_000_000L

        cache.recordRealResult("wifi:old", 1L, "vless:tls:ws", 200L, t0)
        cache.recordRealResult("wifi:fresh", 2L, "vless:reality:tcp", 140L, t0 + 20 * 60 * 1000L)
        cache.recordTcpPings("wifi:fresh", mapOf(2L to 85, 3L to 110), t0 + 20 * 60 * 1000L)
        cache.markBgScanDone("wifi:fresh", t0 + 20 * 60 * 1000L)

        val now = t0 + 35 * 60 * 1000L
        val json = cache.toJson(now)
        val restored = ServerProbeCache(ttlMs = ttl)
        restored.loadFromJson(json, now)

        assertTrue(restored.freshRealDelays("wifi:old", now).isEmpty())
        assertEquals(140L, restored.freshRealDelays("wifi:fresh", now)[2L])
        assertEquals(2L, restored.lastGoodId("wifi:fresh", now))
        assertEquals(85, restored.freshTcpPings("wifi:fresh", now)[2L])
        assertTrue(restored.hasRecentBgScan("wifi:fresh", now))
        assertTrue("vless:reality:tcp" in restored.workedProtocols("wifi:fresh", now))
    }

    @Test
    fun pickWarmCachedWinnerPrefersLastGoodAndSkipsBlacklisted() {
        val cache = ServerProbeCache()
        val now = 5_000_000L
        val servers = listOf(node(1, "TR"), node(2, "DE"), node(3, "NL"))

        cache.recordRealResult("wifi:a", 1L, "vless:tls:ws", 220L, now)
        cache.recordRealResult("wifi:a", 2L, "vless:tls:ws", 150L, now + 100L)
        // Faster server 2 became lastGood
        val winner = FastConnectPolicy.pickWarmCachedWinner(servers, cache, "wifi:a", emptySet(), now + 1000L)
        assertNotNull(winner)
        assertEquals(2L, winner!!.first.id)
        assertEquals(150L, winner.second)

        // If 2 is blacklisted, falls back to cached 1
        val next = FastConnectPolicy.pickWarmCachedWinner(servers, cache, "wifi:a", setOf(2L), now + 1000L)
        assertNotNull(next)
        assertEquals(1L, next!!.first.id)

        // On another network with no cache, returns null
        assertNull(FastConnectPolicy.pickWarmCachedWinner(servers, cache, "cell:other", emptySet(), now + 1000L))
    }

    @Test
    fun selectProbeWaveOrdersWorkedProtocolsAndNearbyAndDiversifiesProtocols() {
        val cache = ServerProbeCache()
        val now = 2_000_000L
        // Network learned that vless:reality:tcp works
        cache.recordRealResult("cell:mci", 99L, "vless:reality:tcp", 160L, now)

        val servers = listOf(
            node(1, "US", "vmess", "vmess://a@s1:443?type=tcp#1"),
            node(2, "TR", "vless", "vless://u@s2:443?security=reality&type=tcp#2"),
            node(3, "DE", "vless", "vless://u@s3:443?security=reality&type=tcp#3"),
            node(4, "TR", "trojan", "trojan://p@s4:443?security=tls&type=ws#4"),
            node(5, "NL", "shadowsocks", "ss://abc@s5:8388#5"),
            node(6, "DE", "vless", "vless://u@s6:443?security=tls&type=grpc#6"),
        )

        val wave = FastConnectPolicy.selectProbeWave(
            servers = servers,
            cache = cache,
            networkKey = "cell:mci",
            blacklistedIds = emptySet(),
            nowMs = now + 5_000L,
            waveSize = 4,
        )
        assertEquals(4, wave.size)
        // First pick should be worked protocol + closest country (TR, id=2)
        assertEquals(2L, wave.first().id)
        // Wave should include multiple protocols (not all identical)
        val protos = wave.map { ProtocolSignature.of(it) }.toSet()
        assertTrue("Expected protocol diversity in wave, got $protos", protos.size >= 3)
    }

    @Test
    fun shouldUpgradeRequiresBigMarginAndNeverSwitchesForTinyGains() {
        // Huge improvement: 450ms -> 180ms (60% faster, 270ms diff) -> upgrade
        assertTrue(FastConnectPolicy.shouldUpgrade(1L, 450L, 2L, 180L))
        // Tiny improvement: 220ms -> 180ms (only 40ms diff) -> stay
        assertFalse(FastConnectPolicy.shouldUpgrade(1L, 220L, 2L, 180L))
        // Small absolute diff even if ratio passes: 150ms -> 80ms (70ms diff < 120ms) -> stay
        assertFalse(FastConnectPolicy.shouldUpgrade(1L, 150L, 2L, 80L))
        // Same server -> never
        assertFalse(FastConnectPolicy.shouldUpgrade(1L, 500L, 1L, 100L))
        // Invalid candidate delay -> never
        assertFalse(FastConnectPolicy.shouldUpgrade(1L, 500L, 2L, -1L))
        // Unknown current delay (-1) with fast candidate (300ms <= 600ms) -> upgrade
        assertTrue(FastConnectPolicy.shouldUpgrade(1L, -1L, 2L, 300L))
        // Unknown current delay (-1) with slow candidate (900ms > 600ms) -> stay
        assertFalse(FastConnectPolicy.shouldUpgrade(1L, -1L, 2L, 900L))
    }

    @Test
    fun pickInstantManualServerUsesPingTestResultImmediately() {
        val cache = ServerProbeCache()
        val now = 3_000_000L
        val deServers = listOf(node(10, "DE"), node(11, "DE"), node(12, "DE"))

        // No pings and no cache -> null (triggers fast probe)
        assertNull(FastConnectPolicy.pickInstantManualServer(deServers, emptyMap(), cache, "wifi:a", emptySet(), now))

        // User ran Ping Test: id=11 has 65ms, id=10 has 140ms, id=12 failed (-1)
        val uiPings = mapOf(10L to 140, 11L to 65, 12L to -1)
        val picked = FastConnectPolicy.pickInstantManualServer(deServers, uiPings, cache, "wifi:a", emptySet(), now)
        assertNotNull(picked)
        assertEquals(11L, picked!!.id)

        // If 11 is blacklisted, picks 10 immediately
        val fallback = FastConnectPolicy.pickInstantManualServer(deServers, uiPings, cache, "wifi:a", setOf(11L), now)
        assertNotNull(fallback)
        assertEquals(10L, fallback!!.id)

        // If UI pings empty, falls back to cached real delay
        cache.recordRealResult("wifi:a", 12L, "vless:tls:ws", 190L, now)
        val fromCache = FastConnectPolicy.pickInstantManualServer(deServers, emptyMap(), cache, "wifi:a", emptySet(), now + 1000L)
        assertNotNull(fromCache)
        assertEquals(12L, fromCache!!.id)
    }

    @Test
    fun selectBgCandidatesExcludesCurrentAndAlreadyFreshRealVerified() {
        val cache = ServerProbeCache()
        val now = 4_000_000L
        val servers = listOf(node(1, "TR"), node(2, "DE"), node(3, "NL"), node(4, "FR"))
        cache.recordRealResult("wifi:a", 1L, "vless:tls:ws", 200L, now)
        cache.recordRealResult("wifi:a", 2L, "vless:tls:ws", 180L, now)

        val bg = FastConnectPolicy.selectBgCandidates(
            servers = servers,
            cache = cache,
            networkKey = "wifi:a",
            blacklistedIds = emptySet(),
            excludeIds = setOf(1L),
            nowMs = now + 2000L,
            limit = 10,
        )
        assertEquals(setOf(3L, 4L), bg.map { it.id }.toSet())
    }
}
