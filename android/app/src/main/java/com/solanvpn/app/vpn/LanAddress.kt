package com.solanvpn.app.vpn

import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class LanCandidate(
    val name: String,
    val ip: String,
)

object LanAddress {
    fun current(): String? = pick(enumerate())

    fun hotspotUp(): Boolean = enumerate().any { rank(it) == 0 }

    fun enumerate(): List<LanCandidate> {
        val found = mutableListOf<LanCandidate>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        interfaces.forEach { nif ->
            val up = try {
                nif.isUp && !nif.isLoopback
            } catch (_: Throwable) {
                false
            }
            if (!up) return@forEach
            nif.inetAddresses?.toList().orEmpty().forEach { address ->
                val ipv4 = address as? Inet4Address ?: return@forEach
                if (ipv4.isLoopbackAddress || !ipv4.isSiteLocalAddress) return@forEach
                val ip = ipv4.hostAddress ?: return@forEach
                found += LanCandidate(nif.name.orEmpty(), ip)
            }
        }
        return found
    }

    fun pick(candidates: List<LanCandidate>): String? {
        return candidates.minWithOrNull(compareBy<LanCandidate> { rank(it) }.thenBy { it.ip })?.ip
    }

    fun rank(candidate: LanCandidate): Int {
        val name = candidate.name.lowercase()
        val ip = candidate.ip
        val hotspotIp = ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") || ip.startsWith("192.168.137.")
        val hotspotName = name.startsWith("ap") || name.contains("swlan") || name.contains("softap") || name.contains("tether")
        return when {
            hotspotName || hotspotIp -> 0
            name.startsWith("wlan") || name.startsWith("wifi") -> 1
            name.startsWith("eth") || name.startsWith("rndis") -> 2
            else -> 3
        }
    }

    fun portOpen(port: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 250)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
