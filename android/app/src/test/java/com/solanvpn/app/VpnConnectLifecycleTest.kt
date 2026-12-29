package com.solanvpn.app

import com.solanvpn.app.vpn.UsageCounters
import com.solanvpn.app.vpn.UsageLedger
import com.solanvpn.app.vpn.VpnConnectPolicy
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.VpnStateMachine
import com.solanvpn.app.vpn.VpnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnConnectLifecycleTest {
    @Test
    fun cancelWorksFromConnectingAndConnected() {
        val machine = VpnStateMachine()
        assertTrue(machine.requestConnect())
        assertTrue(VpnConnectPolicy.tapCancels(machine.phase))
        assertTrue(machine.requestDisconnect())
        assertEquals(VpnPhase.Disconnecting, machine.phase)
        machine.markDisconnected()
        assertFalse(VpnConnectPolicy.tapCancels(machine.phase))

        assertTrue(machine.requestConnect())
        assertTrue(machine.markConnected())
        assertTrue(machine.requestDisconnect())
        machine.markDisconnected()
        assertEquals(VpnPhase.Disconnected, machine.phase)
    }

    @Test
    fun connectTimeoutFiresAtTwentyFiveSeconds() {
        assertFalse(VpnConnectPolicy.timedOut(VpnPhase.Connecting, 1_000L, 13_000L))
        assertFalse(VpnConnectPolicy.timedOut(VpnPhase.Connecting, 1_000L, 25_999L))
        assertTrue(VpnConnectPolicy.timedOut(VpnPhase.Connecting, 1_000L, 26_000L))
        assertFalse(VpnConnectPolicy.timedOut(VpnPhase.Connected, 1_000L, 60_000L))
    }

    @Test
    fun staleDisconnectDoesNotClobberAnInFlightConnect() {
        val local = VpnStatus(phase = VpnPhase.Connecting, seq = 20L, at = 5_000L)
        val disk = VpnStatus(phase = VpnPhase.Disconnected, seq = 10L, at = 4_000L)
        val merged = VpnConnectPolicy.merge(local, disk, osVpn = false, desired = true, connectStartedAt = 5_000L, now = 6_000L)
        assertEquals(VpnPhase.Connecting, merged.phase)
    }

    @Test
    fun broadcastStatusRoundTripKeepsPhaseAndSequence() {
        val status = VpnStatus(
            phase = VpnPhase.Connected,
            message = "",
            mode = "proxy",
            title = "فنلاند",
            up = 12L,
            down = 34L,
            since = 99L,
            seq = 7L,
            at = 8L,
        )
        val restored = VpnStatus.fromJson(status.toJson())
        assertEquals(status, restored)
        assertEquals(VpnPhase.Disconnected, VpnStatus.fromJson(org.json.JSONObject().put("phase", "nope")).phase)
    }

    @Test
    fun userCancelIgnoresAStaleConnectingBroadcast() {
        val local = VpnStatus(phase = VpnPhase.Disconnected, seq = 50L, at = 9_000L)
        val disk = VpnStatus(phase = VpnPhase.Connecting, seq = 40L, at = 8_000L)
        val merged = VpnConnectPolicy.merge(local, disk, osVpn = false, desired = false, connectStartedAt = 0L, now = 9_100L)
        assertEquals(VpnPhase.Disconnected, merged.phase)
    }

    @Test
    fun stuckConnectingOnDiskBecomesTimeoutError() {
        val disk = VpnStatus(phase = VpnPhase.Connecting, at = 1_000L, seq = 3L)
        val merged = VpnConnectPolicy.merge(
            local = VpnStatus(phase = VpnPhase.Connecting),
            disk = disk,
            osVpn = false,
            desired = true,
            connectStartedAt = 1_000L,
            now = 1_000L + VpnConnectPolicy.TIMEOUT_MS,
        )
        assertEquals(VpnPhase.Error, merged.phase)
        assertEquals(VpnConnectPolicy.TIMEOUT_MESSAGE, merged.message)
    }

    @Test
    fun userDisconnectIgnoresAnotherAppsVpnTransport() {
        val local = VpnStatus(phase = VpnPhase.Disconnected, seq = 80L, at = 9_000L)
        val disk = VpnStatus(phase = VpnPhase.Connected, seq = 70L, at = 8_500L)
        val merged = VpnConnectPolicy.merge(local, disk, osVpn = true, desired = false, connectStartedAt = 0L, now = 9_100L)
        assertEquals(VpnPhase.Disconnected, merged.phase)
    }

    @Test
    fun disconnectingStateIsNotReplacedByAStaleConnect() {
        val local = VpnStatus(phase = VpnPhase.Disconnecting, seq = 90L, at = 9_200L)
        val disk = VpnStatus(phase = VpnPhase.Connecting, seq = 85L, at = 9_100L)
        val merged = VpnConnectPolicy.merge(local, disk, osVpn = true, desired = false, connectStartedAt = 0L, now = 9_300L)
        assertEquals(VpnPhase.Disconnecting, merged.phase)
    }

    @Test
    fun usageLedgerClearsWhenTheAccountOrResetEpochChanges() {
        val previous = UsageCounters(lifetimeUp = 4_000L, lifetimeDown = 6_000L, reportedUp = 4_000L, reportedDown = 6_000L, account = "alice", epoch = 1L)
        val switched = UsageLedger.rebound(previous, "bob", 1L)
        assertEquals(0L, switched.lifetimeTotal)
        assertEquals("bob", switched.account)
        val reset = UsageLedger.rebound(previous, "alice", 2L)
        assertEquals(0L, reset.lifetimeUp)
        assertEquals(0L, reset.lifetimeDown)
        assertEquals(2L, reset.epoch)
        val same = UsageLedger.rebound(previous, "alice", 1L)
        assertEquals(10_000L, same.lifetimeTotal)
    }

    @Test
    fun inactiveAccountsAndDisconnectFlagStopTheTunnel() {
        assertTrue(com.solanvpn.app.vpn.AccountGuard.shouldDisconnect("limited", false))
        assertTrue(com.solanvpn.app.vpn.AccountGuard.shouldDisconnect("expired", false))
        assertTrue(com.solanvpn.app.vpn.AccountGuard.shouldDisconnect("disabled", false))
        assertTrue(com.solanvpn.app.vpn.AccountGuard.shouldDisconnect("active", true))
        assertFalse(com.solanvpn.app.vpn.AccountGuard.shouldDisconnect("active", false))
        assertEquals("حجم اشتراک تمام شد", com.solanvpn.app.vpn.AccountGuard.message("limited"))
        assertEquals("اشتراک منقضی شده است", com.solanvpn.app.vpn.AccountGuard.message("expired"))
        assertEquals("حساب غیرفعال شده است", com.solanvpn.app.vpn.AccountGuard.message("disabled"))
    }

    @Test
    fun freshLoginDropsLifetimeBytesEvenWhenTheOldLedgerHasNoAccountName() {
        val legacy = UsageCounters(lifetimeUp = 8_000L, lifetimeDown = 2_000L, reportedUp = 8_000L, reportedDown = 2_000L)
        val kept = UsageLedger.rebound(legacy, "carol", 0L)
        assertEquals(10_000L, kept.lifetimeTotal)
        val cleared = UsageCounters(account = "carol", epoch = 0L)
        assertEquals(0L, cleared.lifetimeTotal)
        assertEquals("carol", cleared.account)
    }

    @Test
    fun usageDeltasDoNotDoubleCountAndSurviveOfflineRetry() {
        val parsed = UsageLedger.parseDeltas("proxy,uplink,100;proxy,downlink,40;direct,uplink,5;")
        // direct traffic is not counted against the quota (only the proxy outbound is).
        assertEquals(100L, parsed.first)
        assertEquals(40L, parsed.second)

        var ledger = UsageCounters().add(parsed.first, parsed.second)
        assertEquals(140L, ledger.unflushed())
        val sentUp = ledger.lifetimeUp
        val sentDown = ledger.lifetimeDown
        // Offline: report fails, reported counters stay put.
        assertEquals(140L, ledger.unflushed())
        ledger = ledger.add(10L, 0L)
        assertEquals(150L, ledger.unflushed())
        ledger = ledger.markReported(sentUp, sentDown)
        assertEquals(10L, ledger.unflushed())
        // Same counters reported again add nothing new.
        val again = ledger.markReported(sentUp, sentDown)
        assertEquals(ledger, again)
        assertEquals(10L, again.unflushed())
    }
}
