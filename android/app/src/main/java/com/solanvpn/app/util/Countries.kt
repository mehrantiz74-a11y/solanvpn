package com.solanvpn.app.util

import com.solanvpn.app.data.ServerNode

private val PERSIAN_COUNTRIES = mapOf(
    "DE" to "آلمان",
    "US" to "آمریکا",
    "TR" to "ترکیه",
    "NL" to "هلند",
    "GB" to "انگلیس",
    "UK" to "انگلیس",
    "CA" to "کانادا",
    "IR" to "ایران",
    "FR" to "فرانسه",
    "FI" to "فنلاند",
    "AE" to "امارات",
    "SE" to "سوئد",
    "NO" to "نروژ",
    "JP" to "ژاپن",
    "SG" to "سنگاپور",
    "RU" to "روسیه",
    "AM" to "ارمنستان",
    "AT" to "اتریش",
    "CH" to "سوئیس",
    "PL" to "لهستان",
    "HK" to "هنگ‌کنگ",
    "KR" to "کره",
    "AU" to "استرالیا",
    "IT" to "ایتالیا",
    "ES" to "اسپانیا",
    "UA" to "اوکراین",
    "KZ" to "قزاقستان",
    "AZ" to "آذربایجان",
    "RO" to "رومانی",
    "BG" to "بلغارستان",
    "IN" to "هند",
)

data class CountryGroup(
    val code: String,
    val name: String,
    val configs: List<ServerNode>,
    val serverCount: Int,
    val bestPing: Int?,
    val pingMeasured: Boolean,
)

fun normalizeCountryCode(code: String): String {
    val clean = code.trim().uppercase()
    return if (clean == "UK") "GB" else clean.ifBlank { "UN" }
}

fun persianCountryName(code: String, fallback: String = ""): String {
    val normalized = normalizeCountryCode(code)
    PERSIAN_COUNTRIES[normalized]?.let { return com.solanvpn.app.ui.L10n.tr(it) }
    val named = fallback.trim()
    if (named.isNotBlank() && named != normalized) return named
    return if (normalized == "UN") "نامشخص" else normalized
}

fun countryFlag(code: String): String {
    val cc = normalizeCountryCode(code)
    if (cc.length != 2 || cc.any { it !in 'A'..'Z' }) return "🌐"
    val first = Character.codePointAt(cc, 0) - 'A'.code + 0x1F1E6
    val second = Character.codePointAt(cc, 1) - 'A'.code + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

fun protocolLabel(protocol: String): String = when (protocol.trim().lowercase()) {
    "vless" -> "VLESS"
    "vmess" -> "VMess"
    "trojan" -> "Trojan"
    "shadowsocks", "ss" -> "Shadowsocks"
    else -> protocol.ifBlank { "سایر" }
}

fun matchesProtocol(node: ServerNode, filter: String): Boolean {
    if (filter == "all" || filter.isBlank()) return true
    val protocol = node.protocol.trim().lowercase()
    return when (filter) {
        "shadowsocks" -> protocol == "shadowsocks" || protocol == "ss"
        else -> protocol == filter
    }
}

fun matchesServerQuery(node: ServerNode, query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    val country = persianCountryName(node.countryCode, node.countryName)
    return listOf(node.name, node.countryName, node.countryCode, country, node.operatorTag, node.protocol, protocolLabel(node.protocol))
        .any { it.contains(needle, ignoreCase = true) }
}

fun pingRank(ping: Int?): Int = when {
    ping != null && ping >= 0 -> ping
    ping != null -> Int.MAX_VALUE - 1
    else -> Int.MAX_VALUE
}

fun sortServersByPing(nodes: List<ServerNode>, pings: Map<Long, Int>): List<ServerNode> {
    return nodes.sortedWith(
        compareBy<ServerNode> { pingRank(pings[it.id]) }.thenBy { it.name }.thenBy { it.id },
    )
}

fun bestRespondingServer(nodes: List<ServerNode>, pings: Map<Long, Int>): ServerNode? {
    return nodes.mapNotNull { node ->
        pings[node.id]?.takeIf { it >= 0 }?.let { node to it }
    }.minByOrNull { it.second }?.first
}

fun groupServersByCountry(nodes: List<ServerNode>, pings: Map<Long, Int>): List<CountryGroup> {
    return nodes.groupBy { normalizeCountryCode(it.countryCode) }.map { (code, configs) ->
        val ordered = sortServersByPing(configs, pings)
        val measured = ordered.mapNotNull { pings[it.id] }
        val successful = measured.filter { it >= 0 }
        CountryGroup(
            code = code,
            name = persianCountryName(code, ordered.firstOrNull()?.countryName.orEmpty()),
            configs = ordered,
            serverCount = ordered.map { it.host.ifBlank { it.maskedIp.ifBlank { it.id.toString() } } }.distinct().size,
            bestPing = successful.minOrNull() ?: measured.minOrNull(),
            pingMeasured = measured.isNotEmpty(),
        )
    }
}

fun sortCountryGroups(groups: List<CountryGroup>, sort: String): List<CountryGroup> {
    return when (sort) {
        "configs" -> groups.sortedWith(compareByDescending<CountryGroup> { it.configs.size }.thenBy { it.name })
        else -> groups.sortedWith(
            compareBy<CountryGroup> { group ->
                when {
                    group.bestPing != null && group.bestPing >= 0 -> group.bestPing
                    group.pingMeasured -> Int.MAX_VALUE - 1
                    else -> Int.MAX_VALUE
                }
            }.thenBy { it.name },
        )
    }
}

fun fastestConfig(group: CountryGroup, pings: Map<Long, Int>): ServerNode? {
    val measured = group.configs.mapNotNull { node -> pings[node.id]?.takeIf { it >= 0 }?.let { node to it } }
    return measured.minByOrNull { it.second }?.first
}

fun pingSignal(bestPing: Int?, measured: Boolean): String = when {
    !measured || bestPing == null || bestPing < 0 -> ""
    bestPing <= 80 -> "▂▄▆"
    bestPing <= 150 -> "▂▄"
    else -> "▂"
}
