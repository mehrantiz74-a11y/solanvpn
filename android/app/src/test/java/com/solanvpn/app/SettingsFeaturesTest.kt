package com.solanvpn.app

import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.BrandIcons
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.ui.UiState
import com.solanvpn.app.ui.clockTheme
import com.solanvpn.app.ui.paletteFor
import com.solanvpn.app.ui.stepBack
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.XrayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFeaturesTest {
    @Test
    fun languageSwitchChangesDirectionAndCopy() {
        L10n.applyLanguage("fa")
        assertTrue(L10n.isRtl())
        assertEquals("تنظیمات", L10n.tr("تنظیمات"))
        L10n.applyLanguage("en")
        assertFalse(L10n.isRtl())
        assertEquals("Settings", L10n.tr("تنظیمات"))
        L10n.applyLanguage("ar")
        assertTrue(L10n.isRtl())
        assertEquals("الإعدادات", L10n.tr("تنظیمات"))
        L10n.applyLanguage("fa")
    }

    @Test
    fun clockThemeFollowsLocalHourBuckets() {
        assertEquals("dawn", clockTheme(6))
        assertEquals("day", clockTheme(12))
        assertEquals("sunset", clockTheme(18))
        assertEquals("cosmic", clockTheme(22))
        assertNotEquals(paletteFor("cosmic", 22).bg, paletteFor("sunset", 22).bg)
        assertEquals(paletteFor("sunset", 18).bg, paletteFor("clock", 18).bg)
    }

    @Test
    fun guideBackStepsOneLevelThenCloses() {
        val open = UiState(boot = Boot.App, guideOpen = true, guideStep = 2, guideSeen = false)
        val previous = open.stepBack()
        assertEquals(1, previous!!.guideStep)
        assertTrue(previous.guideOpen)
        val first = previous.copy(guideStep = 0).stepBack()
        assertFalse(first!!.guideOpen)
        assertTrue(first.guideSeen)
    }

    @Test
    fun brandIconRegistryHasTenSelectableMarks() {
        assertEquals(
            listOf("shield", "rocket", "hooded", "globe", "bolt", "mountain", "s_ribbon", "lock", "cat", "paper_plane"),
            BrandIcons.all.map { it.id },
        )
        assertEquals("shield", BrandIcons.of("missing").id)
        assertEquals(10, BrandIcons.all.map { it.statusRes }.toSet().size)
        assertEquals(10, BrandIcons.all.map { it.alias }.toSet().size)
    }

    @Test
    fun fragmentAndAdBlockAreWrittenIntoRealXrayConfig() {
        val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp")!!
        val plain = XrayConfig.proxy(link, listOf("1.1.1.1"))
        assertFalse(plain.contains("tlshello"))
        assertFalse(plain.contains("doubleclick.net"))
        val filtered = XrayConfig.proxy(link, listOf("1.1.1.1"), fragment = "strong", blockAds = true)
        assertTrue(filtered.contains("tlshello"))
        assertTrue(filtered.contains("50-100"))
        assertTrue(filtered.contains("doubleclick.net"))
        assertTrue(filtered.contains("\"outboundTag\":\"block\""))
        assertEquals("100-200" to "10-20", XrayConfig.fragmentSpec("mild"))
        assertEquals("10-30" to "1-5", XrayConfig.fragmentSpec("very"))
        assertEquals(null, XrayConfig.fragmentSpec("off"))
    }
}
