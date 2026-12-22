package com.solanvpn.app

import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.UiState
import com.solanvpn.app.ui.openDestination
import com.solanvpn.app.ui.openNewsDetail
import com.solanvpn.app.ui.selectDestinationTab
import com.solanvpn.app.ui.stepBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavBackTest {
    private fun app() = UiState(boot = Boot.App)

    @Test
    fun homeBackExitsTheApp() {
        assertNull(app().stepBack())
    }

    @Test
    fun otherTabsReturnHomeBeforeExit() {
        val servers = app().selectDestinationTab(2)
        val home = servers.stepBack()
        assertEquals(0, home!!.tab)
        assertEquals("tabs", home.page)
        assertNull(home.stepBack())
    }

    @Test
    fun subScreenReturnsToItsParent() {
        val dns = app().openDestination("dns")
        val home = dns.stepBack()
        assertEquals(0, home!!.tab)
        assertEquals("tabs", home.page)

        val settings = app().selectDestinationTab(4).openDestination("general")
        val backToSettings = settings.stepBack()
        assertEquals(4, backToSettings!!.tab)
        assertEquals("tabs", backToSettings.page)
        assertEquals(0, backToSettings.stepBack()!!.tab)
    }

    @Test
    fun nestedPagesStepBackOneLevelAtATime() {
        val filter = app().selectDestinationTab(4).openDestination("routes").openDestination("filter")
        val routes = filter.stepBack()
        assertEquals("routes", routes!!.page)
        assertEquals(4, routes.tab)
        val settings = routes.stepBack()
        assertEquals("tabs", settings!!.page)
        assertEquals(4, settings.tab)
    }

    @Test
    fun expandedCountryAndNewsDetailCloseBeforeLeaving() {
        val expanded = app().selectDestinationTab(2).copy(expandedCountry = "DE")
        val collapsed = expanded.stepBack()
        assertEquals("", collapsed!!.expandedCountry)
        assertEquals(2, collapsed.tab)

        val detail = app().openNewsDetail(9)
        assertEquals("news", detail.page)
        assertEquals(9L, detail.newsDetailId)
        val list = detail.stepBack()
        assertEquals(0L, list!!.newsDetailId)
        assertEquals("news", list.page)
        assertEquals("tabs", list.stepBack()!!.page)
    }

    @Test
    fun openTicketClosesBeforeLeavingSupport() {
        val support = app().openDestination("support").copy(openTicketId = 4)
        val closed = support.stepBack()
        assertEquals(0L, closed!!.openTicketId)
        assertEquals("support", closed.page)
        assertEquals("tabs", closed.stepBack()!!.page)
    }

    @Test
    fun dashboardPageOpenedFromBypassTabReturnsToBypass() {
        val dashboard = app().selectDestinationTab(1).openDestination("dns")
        val back = dashboard.stepBack()
        assertEquals(1, back!!.tab)
        assertEquals("tabs", back.page)
        assertEquals(0, back.stepBack()!!.tab)
    }

    @Test
    fun loginBackClosesOpenPanelsBeforeExit() {
        val login = UiState(boot = Boot.Login, apiBase = "http://panel.example", apiOpen = true, referralOpen = true)
        val apiClosed = login.stepBack()
        assertTrue(!apiClosed!!.apiOpen)
        assertTrue(apiClosed.referralOpen)
        val referralClosed = apiClosed.stepBack()
        assertTrue(!referralClosed!!.referralOpen)
        assertNull(referralClosed.stepBack())
    }
}
