package com.solanvpn.app

import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.UiState
import com.solanvpn.app.ui.openDestination
import com.solanvpn.app.ui.selectDestinationTab
import com.solanvpn.app.ui.stepBack
import com.solanvpn.app.vpn.OverlayLive
import com.solanvpn.app.vpn.OverlayPing
import com.solanvpn.app.vpn.OverlayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPingTest {
    @Test
    fun savedOverlayConfigRestoresIntervalTargetAndBubblePosition() {
        val saved = OverlayPing.restore(
            enabled = true,
            seconds = 5,
            host = "8.8.8.8",
            x = 140,
            y = 360,
        )
        assertTrue(saved.enabled)
        assertEquals(5, saved.intervalSec)
        assertEquals("8.8.8.8", saved.target)
        assertEquals(140, saved.x)
        assertEquals(360, saved.y)

        val repaired = OverlayPing.restore(
            enabled = null,
            seconds = 4,
            host = "example.invalid",
            x = null,
            y = null,
        )
        assertFalse(repaired.enabled)
        assertEquals(2, repaired.intervalSec)
        assertEquals("1.1.1.1", repaired.target)
        assertEquals(48, repaired.x)
        assertEquals(220, repaired.y)
    }

    @Test
    fun intervalTargetAndQualityStayOnTheRealThresholds() {
        assertEquals(listOf(1, 2, 3, 5, 10), OverlayPing.intervals)
        assertEquals(2, OverlayPing.cleanInterval(2))
        assertEquals(2, OverlayPing.cleanInterval(4))
        assertEquals(10, OverlayPing.cleanInterval(10))
        assertEquals("1.1.1.1", OverlayPing.targetOf("1.1.1.1").host)
        assertEquals("8.8.8.8", OverlayPing.targetOf("8.8.8.8").host)
        assertEquals("9.9.9.9", OverlayPing.targetOf("9.9.9.9").host)
        assertEquals("85.15.1.14", OverlayPing.targetOf("85.15.1.14").host)
        assertEquals("shatel.ir", OverlayPing.targetOf("85.15.1.14").probeHost)
        assertEquals("کلودفلر", OverlayPing.targetOf("1.1.1.1").label)
        assertEquals("گوگل", OverlayPing.targetOf("8.8.8.8").label)
        assertEquals("Quad9", OverlayPing.targetOf("9.9.9.9").label)
        assertEquals("شاتل", OverlayPing.targetOf("85.15.1.14").label)
        assertEquals("1.1.1.1", OverlayPing.targetOf("example.invalid").host)
        assertEquals("green", OverlayPing.quality(0))
        assertEquals("green", OverlayPing.quality(120))
        assertEquals("orange", OverlayPing.quality(121))
        assertEquals("orange", OverlayPing.quality(250))
        assertEquals("red", OverlayPing.quality(251))
        assertEquals("red", OverlayPing.quality(-1))
        assertEquals("۷۲ ms", OverlayPing.label(72))
        assertEquals("قطع", OverlayPing.label(-1))
        assertEquals("-- ms", OverlayPing.waitingLabel())
    }

    @Test
    fun overlayStateFlowPublishesTheLiveBubbleState() {
        OverlayState.publish(
            OverlayLive(enabled = true, running = true, lastPingMs = 72, quality = "green", intervalSec = 2, target = "1.1.1.1"),
        )
        val live = OverlayState.flow.value
        assertTrue(live.enabled && live.running)
        assertEquals(72, live.lastPingMs)
        assertEquals("green", live.quality)
        assertEquals(2, live.intervalSec)
        assertEquals("1.1.1.1", live.target)
        OverlayState.publish(OverlayLive(enabled = false, running = false, lastPingMs = -1, quality = "red", intervalSec = 5, target = "9.9.9.9"))
        assertEquals(false, OverlayState.flow.value.running)
        assertEquals(-1, OverlayState.flow.value.lastPingMs)
        assertEquals(5, OverlayState.flow.value.intervalSec)
        assertEquals("9.9.9.9", OverlayState.flow.value.target)
    }

    @Test
    fun pingPageReturnsToTheScreenThatOpenedIt() {
        val fromHome = UiState(boot = Boot.App).openDestination("ping")
        assertEquals("ping", fromHome.page)
        assertEquals("tabs", fromHome.stepBack()!!.page)
        val fromSettings = UiState(boot = Boot.App).selectDestinationTab(4).openDestination("ping")
        val back = fromSettings.stepBack()
        assertEquals(4, back!!.tab)
        assertEquals("tabs", back.page)
    }
}
