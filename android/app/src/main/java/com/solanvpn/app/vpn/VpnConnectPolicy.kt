package com.solanvpn.app.vpn

/**
 * Pure connect/disconnect rules shared by the UI process and the :vpn service.
 * An in-memory StateFlow inside :vpn is invisible to the UI process, so the UI
 * merges the shared status file, the package broadcast, and these rules.
 */
object VpnConnectPolicy {
    const val TIMEOUT_MS = 12_000L
    const val OS_VPN_GRACE_MS = 3_000L
    const val TIMEOUT_MESSAGE = "اتصال در ۱۲ ثانیه برقرار نشد. دوباره تلاش کن."

    fun tapCancels(phase: VpnPhase): Boolean {
        return phase == VpnPhase.Connected || phase == VpnPhase.Connecting || phase == VpnPhase.Disconnecting
    }

    fun timedOut(phase: VpnPhase, startedAt: Long, now: Long): Boolean {
        return phase == VpnPhase.Connecting && startedAt > 0L && now - startedAt >= TIMEOUT_MS
    }

    fun merge(
        local: VpnStatus,
        disk: VpnStatus?,
        osVpn: Boolean,
        desired: Boolean,
        connectStartedAt: Long,
        now: Long,
    ): VpnStatus {
        if (timedOut(local.phase, connectStartedAt, now)) {
            val diskPhase = disk?.phase
            if (diskPhase == null || diskPhase == VpnPhase.Connecting || diskPhase == VpnPhase.Disconnected) {
                return local.copy(phase = VpnPhase.Error, message = TIMEOUT_MESSAGE, since = 0L)
            }
        }
        if (!desired && local.phase == VpnPhase.Disconnected && disk != null && disk.phase != VpnPhase.Disconnected && disk.phase != VpnPhase.Error) {
            if (disk.seq <= local.seq || local.seq == 0L) return local
        }
        // A user disconnect stays disconnected even if another VPN app keeps TRANSPORT_VPN up.
        if (!desired && (local.phase == VpnPhase.Disconnected || local.phase == VpnPhase.Disconnecting || local.phase == VpnPhase.Error)) {
            if (local.phase == VpnPhase.Disconnecting && disk?.phase == VpnPhase.Disconnected) {
                return disk
            }
            if (local.phase != VpnPhase.Disconnecting || disk == null || disk.seq <= local.seq || disk.phase == VpnPhase.Connecting || disk.phase == VpnPhase.Connected) {
                return if (local.phase == VpnPhase.Disconnecting) local else local.copy(phase = VpnPhase.Disconnected, message = "", up = 0L, down = 0L, since = 0L)
            }
        }
        if (local.phase == VpnPhase.Disconnecting && disk != null && (disk.phase == VpnPhase.Connecting || disk.phase == VpnPhase.Connected) && disk.seq <= local.seq) {
            return local
        }
        if (disk == null) {
            if (!osVpn && local.phase == VpnPhase.Connected) {
                return local.copy(phase = VpnPhase.Disconnected, message = "", up = 0L, down = 0L, since = 0L)
            }
            return local
        }
        if (local.phase == VpnPhase.Connecting &&
            disk.phase == VpnPhase.Disconnected &&
            desired &&
            !timedOut(VpnPhase.Connecting, connectStartedAt, now)
        ) {
            return local
        }
        if (disk.phase == VpnPhase.Connected && !osVpn) {
            val age = if (disk.at > 0L) now - disk.at else Long.MAX_VALUE
            if (age <= OS_VPN_GRACE_MS) return disk
            return disk.copy(phase = VpnPhase.Disconnected, message = "", up = 0L, down = 0L, since = 0L)
        }
        if (disk.phase == VpnPhase.Connecting && disk.at > 0L && now - disk.at >= TIMEOUT_MS) {
            return disk.copy(phase = VpnPhase.Error, message = TIMEOUT_MESSAGE, since = 0L)
        }
        if (disk.seq > 0L && local.seq > disk.seq && local.phase == VpnPhase.Connecting && disk.phase == VpnPhase.Disconnected) {
            return local
        }
        return disk
    }
}
