package com.solanvpn.app.vpn

import java.io.File

object HotspotClients {
    fun current(
        ownIps: Set<String> = LanAddress.enumerate().map { it.ip }.toSet(),
        lanPort: Int = XrayConfig.DEFAULT_LAN_PORT,
    ): List<String> {
        val ports = setOf(XrayConfig.cleanLanPort(lanPort), XrayConfig.SOCKS_PORT, XrayConfig.HTTP_PORT)
        val found = linkedSetOf<String>()
        found += proxyPeers(read("/proc/net/tcp"), ownIps, ports)
        found += proxyPeers(read("/proc/net/tcp6"), ownIps, ports)
        found += arpPeers(read("/proc/net/arp"), ownIps)
        return found.toList()
    }

    fun proxyPeers(
        table: String,
        ownIps: Set<String> = emptySet(),
        ports: Set<Int> = setOf(XrayConfig.DEFAULT_LAN_PORT, XrayConfig.SOCKS_PORT, XrayConfig.HTTP_PORT),
    ): List<String> {
        val found = linkedSetOf<String>()
        table.lineSequence().drop(1).forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 4) return@forEach
            val local = parseEndpoint(parts[1]) ?: return@forEach
            val remote = parseEndpoint(parts[2]) ?: return@forEach
            val state = parts[3]
            if (state != "01") return@forEach
            if (local.second !in ports) return@forEach
            val ip = remote.first
            if (ip.isBlank() || ip == "0.0.0.0" || ip == "::" || ip.startsWith("127.") || ip in ownIps) return@forEach
            found += ip
        }
        return found.toList()
    }

    fun arpPeers(table: String, ownIps: Set<String> = emptySet()): List<String> {
        val found = linkedSetOf<String>()
        table.lineSequence().drop(1).forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 4) return@forEach
            val ip = parts[0]
            val flags = parts[2]
            val device = parts.last()
            if (flags == "0x0" || flags == "0x00") return@forEach
            if (ip in ownIps || ip.startsWith("127.")) return@forEach
            val hotspot = device.startsWith("ap") || device.contains("swlan") || device.contains("softap") || device.startsWith("wlan")
            if (!hotspot) return@forEach
            if (!ip.matches(Regex("""\d+\.\d+\.\d+\.\d+"""))) return@forEach
            found += ip
        }
        return found.toList()
    }

    fun parseEndpoint(raw: String): Pair<String, Int>? {
        val bits = raw.split(':')
        if (bits.size != 2) return null
        val port = bits[1].toIntOrNull(16) ?: return null
        val ip = if (bits[0].length == 8) ipv4(bits[0]) else ipv6(bits[0])
        return ip to port
    }

    private fun ipv4(hex: String): String {
        val value = hex.toLong(16)
        return listOf(
            value and 0xFF,
            (value shr 8) and 0xFF,
            (value shr 16) and 0xFF,
            (value shr 24) and 0xFF,
        ).joinToString(".")
    }

    private fun ipv6(hex: String): String {
        if (hex.length != 32) return hex
        val bytes = hex.chunked(2).map { it.toInt(16) }
        val reordered = (0 until 16 step 4).flatMap { index ->
            listOf(bytes[index + 3], bytes[index + 2], bytes[index + 1], bytes[index])
        }
        if (reordered.take(10).all { it == 0 } && reordered[10] == 0xFF && reordered[11] == 0xFF) {
            return reordered.takeLast(4).joinToString(".")
        }
        return reordered.chunked(2).joinToString(":") { group ->
            "%02x%02x".format(group[0], group[1])
        }
    }

    private fun read(path: String): String {
        return try {
            File(path).takeIf { it.canRead() }?.readText().orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }
}
