package com.solanvpn.app.vpn

enum class VpnPhase { Disconnected, Connecting, Connected, Disconnecting, Error }

enum class TunnelMode { Proxy, Dns, Telegram }

/**
 * Single-threaded connect/disconnect gate. Double taps and overlapping
 * transitions are ignored so the service cannot start twice.
 */
class VpnStateMachine(phase: VpnPhase = VpnPhase.Disconnected) {
    var phase: VpnPhase = phase
        private set

    fun requestConnect(): Boolean {
        if (phase != VpnPhase.Disconnected && phase != VpnPhase.Error) return false
        phase = VpnPhase.Connecting
        return true
    }

    fun requestReload(): Boolean {
        if (phase == VpnPhase.Disconnecting) return false
        phase = VpnPhase.Connecting
        return true
    }

    fun markConnected(): Boolean {
        if (phase != VpnPhase.Connecting) return false
        phase = VpnPhase.Connected
        return true
    }

    fun requestDisconnect(): Boolean {
        if (phase != VpnPhase.Connected && phase != VpnPhase.Connecting && phase != VpnPhase.Error) return false
        phase = VpnPhase.Disconnecting
        return true
    }

    fun markDisconnected() {
        phase = VpnPhase.Disconnected
    }

    fun fail() {
        phase = VpnPhase.Error
    }
}
