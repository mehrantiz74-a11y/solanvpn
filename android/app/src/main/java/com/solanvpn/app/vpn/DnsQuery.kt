package com.solanvpn.app.vpn

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

data class DnsAnswer(val ok: Boolean, val ms: Int, val detail: String)

object DnsQuery {
    fun lookup(server: String, name: String = "example.com", timeoutMs: Int = 2000): DnsAnswer {
        if (server.isBlank()) return DnsAnswer(false, -1, "DNS خالی است")
        val started = System.nanoTime()
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val query = encode(name)
                val address = InetAddress.getByName(server)
                socket.send(DatagramPacket(query, query.size, address, 53))
                val buffer = ByteArray(512)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                val ms = ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(0)
                val parsed = parseA(response.data, response.length)
                if (parsed.isEmpty()) DnsAnswer(false, ms, "پاسخی از این DNS نیامد")
                else DnsAnswer(true, ms, parsed.joinToString("، "))
            }
        } catch (error: Throwable) {
            DnsAnswer(false, -1, error.message ?: "DNS در دسترس نیست")
        }
    }

    private fun encode(name: String): ByteArray {
        val out = ArrayList<Byte>(64)
        out.add(0); out.add(1)
        out.add(1); out.add(0)
        out.add(0); out.add(1)
        out.add(0); out.add(0)
        out.add(0); out.add(0)
        out.add(0); out.add(0)
        name.split('.').forEach { label ->
            out.add(label.length.toByte())
            label.toByteArray().forEach { out.add(it) }
        }
        out.add(0)
        out.add(0); out.add(1)
        out.add(0); out.add(1)
        return out.toByteArray()
    }

    private fun parseA(data: ByteArray, length: Int): List<String> {
        if (length < 12) return emptyList()
        var index = 12
        while (index < length && data[index].toInt() != 0) {
            val jump = data[index].toInt() and 0xFF
            if (jump and 0xC0 == 0xC0) {
                index += 2
                break
            }
            index += jump + 1
        }
        if (index < length && data[index].toInt() == 0) index++
        index += 4
        val answers = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)
        val found = ArrayList<String>()
        repeat(answers) {
            if (index + 12 > length) return found
            val pointer = data[index].toInt() and 0xFF
            index += if (pointer and 0xC0 == 0xC0) 2 else 1
            if (index + 10 > length) return found
            val type = ((data[index].toInt() and 0xFF) shl 8) or (data[index + 1].toInt() and 0xFF)
            val rdLength = ((data[index + 8].toInt() and 0xFF) shl 8) or (data[index + 9].toInt() and 0xFF)
            index += 10
            if (index + rdLength > length) return found
            if (type == 1 && rdLength == 4) {
                found.add("${data[index].toInt() and 0xFF}.${data[index + 1].toInt() and 0xFF}.${data[index + 2].toInt() and 0xFF}.${data[index + 3].toInt() and 0xFF}")
            }
            index += rdLength
        }
        return found
    }
}
