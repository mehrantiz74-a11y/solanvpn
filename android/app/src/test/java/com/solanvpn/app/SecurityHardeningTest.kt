package com.solanvpn.app

import com.solanvpn.app.data.Account
import com.solanvpn.app.data.LogSanitizer
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.util.vpnDaysFill
import com.solanvpn.app.util.vpnPlanSummary
import com.solanvpn.app.util.vpnVolumeFill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SecurityHardeningTest {
    @Test
    fun androidSourcesContainNoAdminRoutesOrSecrets() {
        val roots = listOf(File("src/main"), File("app/src/main"), File("../app/src/main"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("android sources not found")
        val forbidden = listOf("/api/v1/admin", "/admin", "admin_password", "SolanVPN@Admin", "SOLAN_ADMIN_PASSWORD")
        val hits = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml", "json", "properties") }.forEach { file ->
            val text = file.readText()
            forbidden.forEach { needle ->
                if (text.contains(needle)) hits += "${file.path}: $needle"
            }
        }
        assertTrue(hits.joinToString(), hits.isEmpty())
    }

    @Test
    fun usageAuthAndTunnelSourcesEncryptTokensAndCaptureIpv6() {
        val roots = listOf(File("src/main"), File("app/src/main"), File("../app/src/main"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("android sources not found")
        val auth = root.walkTopDown().first { it.name == "UsageFlush.kt" }.readText()
        assertTrue(auth.contains("KeyVault.cipher"))
        assertFalse(auth.contains("tmp.writeText"))
        val service = root.walkTopDown().first { it.name == "SolanVpnService.kt" }.readText()
        assertTrue(service.contains("fd00:1:fd00::1"))
        assertTrue(service.contains("addRoute(\"::\", 0)"))
        val viewModel = root.walkTopDown().first { it.name == "AppViewModel.kt" }.readText()
        assertTrue(viewModel.contains("UsageFlush.clearSession"))
        assertTrue(viewModel.contains("UsageFlush.report"))
        assertTrue(viewModel.contains("UsageLedger.clear"))
        val logout = viewModel.substring(viewModel.indexOf("fun logout()"))
        val flushAt = logout.indexOf("UsageFlush.flush")
        val apiLogoutAt = logout.indexOf("api.logout")
        val clearAt = logout.indexOf("UsageFlush.clearSession")
        assertTrue(flushAt >= 0 && apiLogoutAt > flushAt && clearAt > flushAt)
        assertTrue(logout.contains("withTimeoutOrNull"))
        assertTrue(auth.contains("usage-report.lock"))
        assertTrue(auth.contains("trafficResetEpoch = counters.epoch"))
    }

    @Test
    fun xrayRoutesIpv6ThroughTheProxyForBuiltAndImportedConfigs() {
        val link = com.solanvpn.app.vpn.LinkParser.parse(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp",
        )!!
        val built = com.solanvpn.app.vpn.XrayConfig.proxy(link, listOf("1.1.1.1"), blockAds = true)
        assertTrue(built.contains("::/0"))
        assertTrue(built.contains("\"outboundTag\":\"proxy\""))
        val raw = com.solanvpn.app.vpn.LinkParser.parse(
            """{"outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-1111-1111-111111111111"}}],"routing":{"rules":[{"type":"field","network":"tcp,udp","outboundTag":"direct"}]}}""",
        )!!
        val imported = com.solanvpn.app.vpn.XrayConfig.proxy(raw, listOf("1.1.1.1"))
        val rules = org.json.JSONObject(imported).getJSONObject("routing").getJSONArray("rules")
        val first = rules.getJSONObject(0)
        assertEquals("::/0", first.getJSONArray("ip").getString(0))
        assertEquals("proxy", first.getString("outboundTag"))
    }

    @Test
    fun homeAndBypassTabsSwapTheirScreensAndKeepConnectNavigation() {
        val roots = listOf(File("src/main"), File("app/src/main"), File("../app/src/main"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("android sources not found")
        val shell = root.walkTopDown().first { it.name == "Shell.kt" }.readText()
        assertTrue(shell.contains("0 -> VpnTab(state, actions)"))
        assertTrue(shell.contains("1 -> HomeTab(state, actions)"))
        assertTrue(shell.contains("L10n.tr(\"خانه\")"))
        assertTrue(shell.contains("L10n.tr(\"تحریم‌شکن\")"))
        assertTrue(shell.contains("actions.onTab(0)"))
        assertFalse(shell.contains("actions.onTab(1)"))
        val viewModel = root.walkTopDown().first { it.name == "AppViewModel.kt" }.readText()
        assertTrue(viewModel.contains("selectDestinationTab(0)"))
        assertFalse(viewModel.contains("selectDestinationTab(1)"))
    }

    @Test
    fun releaseBuildUsesHttpsDomainAndRejectsCleartext() {
        assertEquals("https://solan.mehransrv.ir", com.solanvpn.app.data.DEFAULT_API_BASE_URL)
        assertEquals("https://solan.mehransrv.ir", com.solanvpn.app.data.canonicalApiBase("http://185.252.151.77"))
        assertEquals("https://solan.mehransrv.ir", com.solanvpn.app.data.canonicalApiBase(""))
        val roots = listOf(File("src/main"), File("app/src/main"), File("../app/src/main"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("android sources not found")
        val manifest = root.walkTopDown().first { it.name == "AndroidManifest.xml" }.readText()
        assertTrue(manifest.contains("android:usesCleartextTraffic=\"false\""))
        assertFalse(manifest.contains("android:usesCleartextTraffic=\"true\""))
        val network = root.walkTopDown().first { it.name == "network_security_config.xml" }.readText()
        assertTrue(network.contains("cleartextTrafficPermitted=\"false\""))
        assertFalse(network.contains("185.252.151.77"))
        val releaseManifest = listOf(File("src/release/AndroidManifest.xml"), File("app/src/release/AndroidManifest.xml"), File("../app/src/release/AndroidManifest.xml"))
            .firstOrNull { it.isFile } ?: error("release manifest not found")
        assertTrue(releaseManifest.readText().contains("android:usesCleartextTraffic=\"false\""))
    }

    @Test
    fun crashLogsHideSubscriptionKeysAndSessionTokens() {
        val cleaned = LogSanitizer.sanitize(
            "subscription SLN-ABCD-1234-EFGH token=live-secret Bearer abc.def.ghi eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature",
        )
        assertFalse(cleaned.contains("SLN-ABCD-1234-EFGH"))
        assertFalse(cleaned.contains("live-secret"))
        assertFalse(cleaned.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(cleaned.contains("[کلید پنهان]") || cleaned.contains("[پنهان]"))
    }

    @Test
    fun vpnPlanSummaryUsesRealGuestDaysAndVolume() {
        L10n.applyLanguage("fa")
        val account = Account(
            username = "guest-1",
            isGuest = true,
            remainingDays = 13,
            expiresAt = "2027-01-04T00:00:00Z",
            unlimited = false,
            trafficLimitBytes = 3L * 1024 * 1024 * 1024,
            usedBytes = 0L,
            remainingSeconds = 13L * 86400,
            createdAt = "2026-12-22T00:00:00Z",
        )
        assertEquals("مهمان · ۱۳ روز · ۳٫۰ گیگ", vpnPlanSummary(account))
        assertEquals(1f, vpnVolumeFill(account, 0L), 0.001f)
        assertTrue(vpnDaysFill(account) > 0.9f)
        val exhausted = account.copy(usedBytes = account.trafficLimitBytes ?: 0L, remainingDays = 0, remainingSeconds = 0L)
        assertEquals(0f, vpnVolumeFill(exhausted, 0L), 0.001f)
    }
}
