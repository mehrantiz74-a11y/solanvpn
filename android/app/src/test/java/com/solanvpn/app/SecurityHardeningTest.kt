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
        val forbidden = listOf("/api/v1/admin", "/admin", "admin_password", "[redacted]", "SOLAN_ADMIN_PASSWORD")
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
