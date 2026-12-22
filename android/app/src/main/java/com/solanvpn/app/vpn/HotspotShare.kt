package com.solanvpn.app.vpn

object HotspotShare {
    val presetPorts = listOf(8080, 1080, 10808, 2080)

    fun validPort(raw: String): Int? {
        val port = raw.trim().toIntOrNull() ?: return null
        return port.takeIf { it in 1024..65535 }
    }

    fun wifiPayload(ssid: String, password: String): String {
        val type = if (password.isBlank()) "nopass" else "WPA"
        return "WIFI:T:$type;S:${escape(ssid)};P:${escape(password)};;"
    }

    fun telegramPayload(ip: String, port: Int): String = "tg://socks?server=$ip&port=$port"

    fun escape(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') append('\\')
            append(ch)
        }
    }
}
