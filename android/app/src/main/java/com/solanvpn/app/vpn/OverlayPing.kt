package com.solanvpn.app.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class OverlayTarget(val host: String, val label: String, val probeHost: String = host, val probePort: Int = 443)

data class OverlayLive(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val lastPingMs: Int = -1,
    val quality: String = "red",
    val intervalSec: Int = 2,
    val target: String = "1.1.1.1",
)

data class OverlaySaved(
    val enabled: Boolean = false,
    val intervalSec: Int = 2,
    val target: String = "1.1.1.1",
    val x: Int = 48,
    val y: Int = 220,
)

object OverlayPing {
    val intervals = listOf(1, 2, 3, 5, 10)
    val targets = listOf(
        OverlayTarget("1.1.1.1", "کلودفلر"),
        OverlayTarget("8.8.8.8", "گوگل"),
        OverlayTarget("9.9.9.9", "Quad9"),
        OverlayTarget("85.15.1.14", "شاتل", probeHost = "shatel.ir"),
    )

    fun cleanInterval(seconds: Int): Int = if (seconds in intervals) seconds else 2

    fun targetOf(host: String): OverlayTarget = targets.firstOrNull { it.host == host } ?: targets.first()

    fun restore(
        enabled: Boolean?,
        seconds: Int?,
        host: String?,
        x: Int?,
        y: Int?,
    ): OverlaySaved = OverlaySaved(
        enabled = enabled == true,
        intervalSec = cleanInterval(seconds ?: 2),
        target = targetOf(host ?: "1.1.1.1").host,
        x = x ?: 48,
        y = y ?: 220,
    )

    fun quality(ms: Int): String = when {
        ms < 0 -> "red"
        ms <= 120 -> "green"
        ms <= 250 -> "orange"
        else -> "red"
    }

    fun label(ms: Int): String = when {
        ms < 0 -> "قطع"
        else -> "${fa(ms)} ms"
    }

    fun waitingLabel(): String = "-- ms"

    fun fa(value: Int): String = value.toString().map { ch ->
        if (ch in '0'..'9') "۰۱۲۳۴۵۶۷۸۹"[ch - '0'] else ch
    }.joinToString("")

    fun measure(connected: Boolean, host: String, timeoutMs: Int = 1800): Int {
        return if (connected) tunnelPing(timeoutMs) else directPing(targetOf(host), timeoutMs)
    }

    fun tunnelPing(timeoutMs: Int = 1800): Int {
        val http = httpProxyPing(XrayConfig.HTTP_PORT, timeoutMs)
        if (http >= 0) return http
        return socksPing(XrayConfig.SOCKS_PORT, "1.1.1.1", 443, timeoutMs)
    }

    fun directPing(target: OverlayTarget, timeoutMs: Int = 1800): Int {
        val tcp = tcpPing(target.host, target.probePort, timeoutMs)
        if (tcp >= 0) return tcp
        val tls = tlsPing(target.host, target.probePort, timeoutMs)
        if (tls >= 0) return tls
        if (target.probeHost != target.host) {
            val named = tcpPing(target.probeHost, 443, timeoutMs)
            if (named >= 0) return named
            val namedTls = tlsPing(target.probeHost, 443, timeoutMs)
            if (namedTls >= 0) return namedTls
        }
        val dns = DnsQuery.lookup(target.host, timeoutMs = timeoutMs)
        return if (dns.ok) dns.ms else -1
    }

    private fun tlsPing(host: String, port: Int, timeoutMs: Int): Int {
        val started = System.nanoTime()
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket() as SSLSocket).use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.startHandshake()
                elapsed(started)
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun tcpPing(host: String, port: Int, timeoutMs: Int): Int {
        val started = System.nanoTime()
        return try {
            Socket().use { socket -> socket.connect(InetSocketAddress(host, port), timeoutMs) }
            elapsed(started)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun httpProxyPing(port: Int, timeoutMs: Int): Int {
        val started = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                socket.soTimeout = timeoutMs
                val request = "GET http://www.gstatic.com/generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(request.toByteArray())
                socket.getOutputStream().flush()
                val buffer = ByteArray(256)
                val read = socket.getInputStream().read(buffer)
                if (read <= 0) return -1
                val head = String(buffer, 0, read)
                if (!head.contains(" 204") && !head.contains(" 200")) return -1
                elapsed(started)
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun socksPing(port: Int, host: String, destPort: Int, timeoutMs: Int): Int {
        val started = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                socket.soTimeout = timeoutMs
                val out = socket.getOutputStream()
                val input = socket.getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val greet = ByteArray(2)
                if (input.read(greet) < 2 || greet[0] != 0x05.toByte() || greet[1] != 0x00.toByte()) return -1
                val ip = host.split('.').map { it.toInt().toByte() }
                if (ip.size != 4) return -1
                out.write(
                    byteArrayOf(0x05, 0x01, 0x00, 0x01, ip[0], ip[1], ip[2], ip[3], (destPort shr 8).toByte(), destPort.toByte()),
                )
                out.flush()
                val reply = ByteArray(10)
                if (input.read(reply) < 2 || reply[1] != 0x00.toByte()) return -1
                elapsed(started)
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun elapsed(started: Long): Int = ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(0)
}

object OverlayState {
    private val mutable = MutableStateFlow(OverlayLive())
    val flow: StateFlow<OverlayLive> = mutable.asStateFlow()

    fun publish(next: OverlayLive) {
        mutable.value = next
    }

    fun update(block: (OverlayLive) -> OverlayLive) {
        mutable.value = block(mutable.value)
    }
}
