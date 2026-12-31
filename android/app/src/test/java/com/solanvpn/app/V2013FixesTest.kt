package com.solanvpn.app

import com.solanvpn.app.data.ErrorReportPolicy
import com.solanvpn.app.data.ProcessPingStore
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.ui.SettingsHub
import com.solanvpn.app.ui.UnreadBadge
import com.solanvpn.app.vpn.FastConnectPolicy
import com.solanvpn.app.vpn.ServerProbeCache
import com.solanvpn.app.vpn.VpnConnectPolicy
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.VpnStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2013FixesTest {

    @After
    fun tearDown() {
        ProcessPingStore.clear()
        L10n.applyLanguage("fa")
    }

    private fun node(id: Long, country: String = "DE", protocol: String = "vless"): ServerNode = ServerNode(
        id = id,
        name = "$country-$id",
        countryCode = country,
        countryName = country,
        operatorTag = "",
        dedicated = false,
        ai = false,
        recommended = false,
        configUri = "$protocol://11111111-1111-1111-1111-111111111111@s$id.example.com:443?security=tls&type=ws#s$id",
        host = "s$id.example.com",
        port = 443,
        maskedIp = "1.2.3.$id",
        protocol = protocol,
    )

    @Test
    fun staleConnectingAttemptCannotReviveErrorSpinner() {
        val localErr = VpnStatus(
            phase = VpnPhase.Error,
            message = "اتصال برقرار نشد: سرویس اتصال شروع نشد",
            seq = 2000L,
            at = 2000L,
            attemptId = 102L,
        )
        val staleDisk = VpnStatus(
            phase = VpnPhase.Connecting,
            message = "در حال تست...",
            seq = 2500L,
            at = 2500L,
            attemptId = 101L,
        )
        val merged = VpnConnectPolicy.merge(
            local = localErr,
            disk = staleDisk,
            osVpn = false,
            desired = false,
            connectStartedAt = 0L,
            now = 3000L,
        )
        assertEquals(VpnPhase.Error, merged.phase)
        assertEquals(102L, merged.attemptId)
        assertEquals(localErr.message, merged.message)
    }

    @Test
    fun errorStatePreservedWhenDesiredClearedAndDiskNull() {
        val localErr = VpnStatus(
            phase = VpnPhase.Error,
            message = "ساخت تونل VPN ممکن نشد",
            seq = 2000L,
            at = 2000L,
            attemptId = 55L,
        )
        val merged = VpnConnectPolicy.merge(
            local = localErr,
            disk = null,
            osVpn = false,
            desired = false,
            connectStartedAt = 0L,
            now = 4000L,
        )
        assertEquals(VpnPhase.Error, merged.phase)
        assertEquals(localErr.message, merged.message)
    }

    @Test
    fun foregroundStartRetryPolicyIsShortAndBounded() {
        assertEquals(150L, VpnConnectPolicy.foregroundStartRetryDelayMs(0))
        assertEquals(350L, VpnConnectPolicy.foregroundStartRetryDelayMs(1))
        assertNull(VpnConnectPolicy.foregroundStartRetryDelayMs(2))
    }

    @Test
    fun diagnosticEventIncludesMetadataSanitizesSecretsAndAppearsInReportLogs() {
        val evt = ErrorReportPolicy.formatConnectEvent(
            stage = "bridge_start_fgs_failed",
            phase = "Error",
            attemptId = 777L,
            elapsedMs = 512L,
            error = IllegalStateException("ForegroundServiceStartNotAllowedException token=secret123 192.168.1.9"),
            detail = "retry_index=2",
        )
        assertTrue(evt.contains("stage=bridge_start_fgs_failed"))
        assertTrue(evt.contains("phase=Error"))
        assertTrue(evt.contains("attempt=777"))
        assertTrue(evt.contains("elapsed_ms=512"))
        assertTrue(evt.contains("exc=IllegalStateException"))
        assertFalse(evt.contains("secret123"))

        val logs = ErrorReportPolicy.buildReportLogs(
            summary = "start failed",
            rawLogText = "2026-12-31 old line",
            currentEvent = evt,
        )
        assertTrue(logs.contains("attempt=777"))
        assertTrue(logs.contains("stage=bridge_start_fgs_failed"))
    }

    @Test
    fun pickWarmCachedWinnerPrefersLowestPingEvenIfLastGoodIsSlower() {
        val cache = ServerProbeCache()
        val now = 10_000_000L
        val servers = listOf(node(1, "DE"), node(2, "TR"), node(3, "NL"))

        cache.recordRealResult("wifi:home", 2L, "vless:tls:ws", 95L, now)
        // Manually pin a slower server as lastGood
        cache.recordLastGood("wifi:home", 1L, "vless:tls:ws", 320L, now + 500L)

        val winner = FastConnectPolicy.pickWarmCachedWinner(servers, cache, "wifi:home", emptySet(), now + 1000L)
        assertNotNull(winner)
        assertEquals(2L, winner!!.first.id)
        assertEquals(95L, winner.second)
    }

    @Test
    fun selectProbeWavePrioritizesLowestMeasuredTcpPing() {
        val cache = ServerProbeCache()
        val now = 10_000_000L
        val servers = listOf(node(1, "US"), node(2, "US"), node(3, "TR"), node(4, "DE"))
        cache.recordTcpPings("wifi:home", mapOf(1L to 240, 2L to 72, 4L to 115), now)

        val wave = FastConnectPolicy.selectProbeWave(
            servers = servers,
            cache = cache,
            networkKey = "wifi:home",
            blacklistedIds = emptySet(),
            nowMs = now + 1000L,
            waveSize = 4,
        )
        assertEquals(2L, wave[0].id)
        assertEquals(4L, wave[1].id)
        assertEquals(1L, wave[2].id)
    }

    @Test
    fun rankWaveWinnersPicksLowestPingNotFirstResponder() {
        val slowFirst = node(10, "DE") to 380L
        val fastSecond = node(11, "TR") to 110L
        val failed = node(12, "NL") to -1L
        val ranked = FastConnectPolicy.rankWaveWinners(listOf(slowFirst, failed, fastSecond))
        assertEquals(listOf(11L, 10L), ranked.map { it.first.id })
    }

    @Test
    fun processPingStorePersistsAcrossSnapshotsAndResetsOnClear() {
        ProcessPingStore.clear()
        assertTrue(ProcessPingStore.snapshotServers().isEmpty())
        assertTrue(ProcessPingStore.snapshotDns().isEmpty())

        ProcessPingStore.putServers(mapOf(1L to 88, 2L to 145))
        ProcessPingStore.putDns(mapOf(10L to 34))

        // Simulates a recreated ViewModel reading from the process-scoped holder
        assertEquals(mapOf(1L to 88, 2L to 145), ProcessPingStore.snapshotServers())
        assertEquals(mapOf(10L to 34), ProcessPingStore.snapshotDns())

        // Simulates logout / process exit reset
        ProcessPingStore.clear()
        assertTrue(ProcessPingStore.snapshotServers().isEmpty())
        assertTrue(ProcessPingStore.snapshotDns().isEmpty())
    }

    @Test
    fun unreadBadgeFormatsPersianDigitsAndHidesWhenZero() {
        L10n.applyLanguage("fa")
        assertNull(UnreadBadge.format(0))
        assertNull(UnreadBadge.format(-2))
        assertEquals("۱ پیام", UnreadBadge.format(1))
        assertEquals("۱۲ پیام", UnreadBadge.format(12))
    }

    @Test
    fun dynamicVersionUsesBuildConfigV2013AndPersianDigits() {
        L10n.applyLanguage("fa")
        assertEquals("2.0.13", BuildConfig.VERSION_NAME)
        assertEquals(15, BuildConfig.VERSION_CODE)
        assertEquals("خطاها، نسخهٔ 2.0.13", SettingsHub.reportsSubtitle(BuildConfig.VERSION_NAME))
        assertEquals("صولان وی‌پی‌ان · نسخهٔ ۲.۰.۱۳", SettingsHub.aboutTitle(BuildConfig.VERSION_NAME))
        L10n.applyLanguage("en")
        assertEquals("SolanVPN · version 2.0.13", SettingsHub.aboutTitle(BuildConfig.VERSION_NAME))
    }
}
