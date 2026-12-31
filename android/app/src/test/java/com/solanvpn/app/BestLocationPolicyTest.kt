package com.solanvpn.app

import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.vpn.BestLocationPolicy
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.ServerBlacklist
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.VpnStatus
import com.solanvpn.app.vpn.WatchdogTracker
import com.solanvpn.app.vpn.XrayConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestLocationPolicyTest {

    private fun node(id: Long, name: String, country: String = "DE"): ServerNode = ServerNode(
        id = id,
        name = name,
        countryCode = country,
        countryName = country,
        protocol = "vless",
        host = "s$id.example.com",
        port = 443,
        configUri = "vless://11111111-1111-1111-1111-111111111111@s$id.example.com:443?encryption=none&security=tls&type=ws#s$id",
        operatorTag = "",
        dedicated = false,
        ai = false,
        recommended = false,
        maskedIp = "1.2.3.$id",
    )

    @Test
    fun blacklistExpiresAfterTtlAndClearsOnMarkGood() {
        val bl = ServerBlacklist(ttlMs = 600_000L)
        bl.markBad(10L, nowMs = 1_000L)
        bl.markBad(20L, nowMs = 100_000L)

        assertTrue(bl.isBad(10L, nowMs = 600_999L))
        assertFalse(bl.isBad(10L, nowMs = 601_000L))
        assertTrue(bl.isBad(20L, nowMs = 601_000L))

        bl.markGood(20L)
        assertFalse(bl.isBad(20L, nowMs = 601_000L))

        // JSON round-trip prunes expired entries
        bl.markBad(30L, nowMs = 1_000L)
        bl.markBad(40L, nowMs = 500_000L)
        val json = bl.toJson(nowMs = 650_000L)
        val restored = ServerBlacklist(ttlMs = 600_000L)
        restored.loadFromJson(json, nowMs = 650_000L)
        assertFalse(restored.isBad(30L, nowMs = 650_000L))
        assertTrue(restored.isBad(40L, nowMs = 650_000L))
    }

    @Test
    fun selectProbeCandidatesSkipsBlacklistedAndFallsBackWhenAllBlacklisted() {
        val servers = listOf(node(1, "A"), node(2, "B"), node(3, "C"), node(4, "D"))
        val pings = mapOf(1L to 25, 2L to 40, 3L to 80, 4L to 120)

        val picked = BestLocationPolicy.selectProbeCandidates(
            servers = servers,
            tcpPings = pings,
            blacklistedIds = setOf(1L),
            triedIds = setOf(2L),
            maxCount = 2,
        )
        assertEquals(listOf(3L, 4L), picked.map { it.id })

        // When all untried servers are blacklisted, fall back to them instead of returning empty
        val fallback = BestLocationPolicy.selectProbeCandidates(
            servers = servers,
            tcpPings = pings,
            blacklistedIds = setOf(1L, 2L, 3L, 4L),
            triedIds = setOf(1L),
            maxCount = 2,
        )
        assertEquals(listOf(2L, 3L), fallback.map { it.id })
    }

    @Test
    fun rankCandidatesPrefersRealDelayOverDeadLowTcpPingServer() {
        // Server 1 has lowest TCP ping (20ms) but is DEAD (realDelay = -1).
        // Server 2 has higher TCP ping (110ms) and realDelay = 450ms.
        // Server 3 has TCP ping 90ms and realDelay = 220ms.
        val s1 = node(1, "DeadLowPing")
        val s2 = node(2, "WorkingSlow")
        val s3 = node(3, "WorkingFast")
        val s4 = node(4, "UnprobedBackup")
        val all = listOf(s1, s2, s3, s4)
        val tcp = mapOf(1L to 20, 2L to 110, 3L to 90, 4L to 200)
        val real = mapOf(1L to -1L, 2L to 450L, 3L to 220L)

        val ranked = BestLocationPolicy.rankCandidates(
            probeCandidates = listOf(s1, s3, s2),
            realDelays = real,
            allServers = all,
            tcpPings = tcp,
            blacklistedIds = emptySet(),
            maxAttempts = 5,
        )
        // Server 3 (220ms) first, Server 2 (450ms) second, Server 4 (unprobed) third.
        // Dead Server 1 is NOT included since working/unprobed servers exist.
        assertEquals(listOf(3L, 2L, 4L), ranked.map { it.id })
    }

    @Test
    fun rankCandidatesFallsBackToTcpCandidatesWhenAllRealProbesFail() {
        val s1 = node(1, "A")
        val s2 = node(2, "B")
        val tcp = mapOf(1L to 50, 2L to 30)
        val real = mapOf(1L to -1L, 2L to -1L)

        val ranked = BestLocationPolicy.rankCandidates(
            probeCandidates = listOf(s2, s1),
            realDelays = real,
            allServers = listOf(s1, s2),
            tcpPings = tcp,
            blacklistedIds = emptySet(),
            maxAttempts = 5,
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
    }

    @Test
    fun probeConfigHasEmptyInboundsForBothUriAndRawJson() {
        val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?encryption=none&security=tls&type=ws#test")!!
        val probeJson = JSONObject(XrayConfig.probe(link, listOf("1.1.1.1")))
        assertEquals(0, probeJson.getJSONArray("inbounds").length())
        assertEquals("none", probeJson.getJSONObject("log").getString("loglevel"))
        assertEquals("proxy", probeJson.getJSONArray("outbounds").getJSONObject(0).getString("tag"))

        val rawConfig = """{"inbounds":[{"tag":"tun","protocol":"tun"}],"outbounds":[{"tag":"proxy","protocol":"freedom"}]}"""
        val rawLink = link.copy(rawConfig = rawConfig)
        val rawProbe = JSONObject(XrayConfig.probe(rawLink, listOf("1.1.1.1")))
        assertEquals(0, rawProbe.getJSONArray("inbounds").length())
    }

    @Test
    fun watchdogSkipsWhenTrafficFlowsAndSwitchesAfterTwoFailures() {
        val wd = WatchdogTracker(intervalMs = 45_000L, maxFailures = 2, maxSwitchesPerHour = 2)
        wd.reset(nowMs = 1_000L, currentDownBytes = 100L)

        // Too early
        assertFalse(wd.shouldProbe(nowMs = 30_000L, currentDownBytes = 100L, isAutoSelected = true, networkLost = false))
        // Manual mode -> never probes
        assertFalse(wd.shouldProbe(nowMs = 50_000L, currentDownBytes = 100L, isAutoSelected = false, networkLost = false))
        // Network lost -> skips
        assertFalse(wd.shouldProbe(nowMs = 50_000L, currentDownBytes = 100L, isAutoSelected = true, networkLost = true))
        // Traffic flowing -> skips probe
        assertFalse(wd.shouldProbe(nowMs = 50_000L, currentDownBytes = 500L, isAutoSelected = true, networkLost = false))
        // Stalled after 45s -> probes
        assertTrue(wd.shouldProbe(nowMs = 96_000L, currentDownBytes = 500L, isAutoSelected = true, networkLost = false))
        // First failure does not switch
        assertFalse(wd.recordProbeResult(ok = false, nowMs = 97_000L))
        // Second consecutive failure triggers switch #1
        assertTrue(wd.recordProbeResult(ok = false, nowMs = 145_000L))
        // Third & fourth failures trigger switch #2
        assertFalse(wd.recordProbeResult(ok = false, nowMs = 200_000L))
        assertTrue(wd.recordProbeResult(ok = false, nowMs = 250_000L))
        // Rate limited at maxSwitchesPerHour = 2
        assertFalse(wd.recordProbeResult(ok = false, nowMs = 300_000L))
        assertFalse(wd.recordProbeResult(ok = false, nowMs = 350_000L))
    }

    @Test
    fun vpnStatusPreservesServerIdInJsonRoundTrip() {
        val status = VpnStatus(phase = VpnPhase.Connected, title = "Germany", serverId = 42L, seq = 9L, at = 10L)
        val restored = VpnStatus.fromJson(status.toJson())
        assertEquals(42L, restored.serverId)
        assertEquals(status, restored)
    }

    @Test
    fun fastProbeStopsEarlyAfterFirstSuccess() {
        val f = com.solanvpn.app.vpn.FastProbePolicy
        // No success yet: wait up to the hard timeout.
        assertEquals(10_000L + f.PROBE_HARD_TIMEOUT_MS, f.deadline(10_000L, null, Long.MAX_VALUE))
        // First success slower than 300 ms: wait about 1 s more.
        assertEquals(12_000L + f.FIRST_RESULT_GRACE_MS, f.deadline(10_000L, 12_000L, 650L))
        // First success under 300 ms: finish immediately.
        assertEquals(12_000L, f.deadline(10_000L, 12_000L, 180L))
        // Grace never goes past the hard timeout.
        assertEquals(10_000L + f.PROBE_HARD_TIMEOUT_MS, f.deadline(10_000L, 10_000L + f.PROBE_HARD_TIMEOUT_MS - 200L, 900L))
    }
}
