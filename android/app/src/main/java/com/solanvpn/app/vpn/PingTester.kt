package com.solanvpn.app.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class PingTarget(val id: Long, val host: String, val port: Int)

data class PingResult(val ms: Int, val method: String) {
    val ok: Boolean get() = ms >= 0
}

class PingTester(
    private val timeoutMs: Int = 2500,
    private val concurrency: Int = 8,
) {
    suspend fun ping(host: String, port: Int): PingResult = withContext(Dispatchers.IO) {
        if (host.isBlank() || port !in 1..65535) return@withContext PingResult(-1, "tcp")
        val started = System.nanoTime()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                val tcpMs = elapsed(started)
                if (port == 443) return@withContext PingResult(tcpMs, "tcp")
                try {
                    socket.soTimeout = timeoutMs.coerceAtMost(1200)
                    val out = socket.getOutputStream()
                    out.write("HEAD / HTTP/1.0\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    val buffer = ByteArray(32)
                    val read = socket.getInputStream().read(buffer)
                    if (read > 0) PingResult(elapsed(started), "http") else PingResult(tcpMs, "tcp")
                } catch (_: Throwable) {
                    PingResult(tcpMs, "tcp")
                }
            }
        } catch (_: Throwable) {
            PingResult(-1, "tcp")
        }
    }

    suspend fun pingAll(
        targets: List<PingTarget>,
        onResult: suspend (Long, PingResult) -> Unit = { _, _ -> },
    ): Map<Long, PingResult> = coroutineScope {
        val gate = Semaphore(concurrency)
        targets.map { target ->
            async {
                gate.withPermit {
                    val result = ping(target.host, target.port)
                    onResult(target.id, result)
                    target.id to result
                }
            }
        }.awaitAll().toMap()
    }

    private fun elapsed(started: Long): Int = ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(0)
}
