package com.solanvpn.app

import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.SettingsHub
import com.solanvpn.app.ui.UiState
import com.solanvpn.app.ui.openDestination
import com.solanvpn.app.ui.selectDestinationTab
import com.solanvpn.app.ui.stepBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsHubTest {
    @Test
    fun hubHasSixCardsAndRoutesEachSubScreen() {
        assertEquals(6, SettingsHub.cards.size)
        assertEquals(
            listOf("general", "vpnsettings", "routes", "hotspot", "permissions", "reports"),
            SettingsHub.cards.map { it.page },
        )
        assertEquals("vpnsettings", SettingsHub.destination("vpn"))
        assertEquals("reports", SettingsHub.destination("reports"))
        assertNull(SettingsHub.destination("missing"))
        assertEquals("خاموش", SettingsHub.hotspotSubtitle(false))
        assertEquals("روشن", SettingsHub.hotspotSubtitle(true))
        assertEquals("خطاها، نسخهٔ 2.0.1", SettingsHub.reportsSubtitle("2.0.1"))
    }

    @Test
    fun systemBackFromEveryHubScreenReturnsToSettings() {
        SettingsHub.cards.forEach { card ->
            val opened = UiState(boot = Boot.App).selectDestinationTab(4).openDestination(card.page)
            assertEquals(card.page, opened.page)
            val back = opened.stepBack()
            assertEquals("tabs", back!!.page)
            assertEquals(4, back.tab)
        }
        val nested = UiState(boot = Boot.App)
            .selectDestinationTab(4)
            .openDestination("reports")
            .openDestination("logs")
        val reports = nested.stepBack()
        assertEquals("reports", reports!!.page)
        val hub = reports.stepBack()
        assertEquals("tabs", hub!!.page)
        assertEquals(4, hub.tab)
    }
}
