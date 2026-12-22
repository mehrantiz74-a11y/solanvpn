package com.solanvpn.app.util

fun normalizeSupportUrl(raw: String, kind: String): String {
    var text = raw.trim()
    if (text.isEmpty()) return ""
    val lower = text.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return text
    if (text.startsWith("@")) text = text.drop(1).trim()
    val hostish = text.trimStart('/')
    val prefixes = listOf("t.me/", "telegram.me/", "wa.me/", "api.whatsapp.com/", "instagram.com/", "www.instagram.com/", "www.t.me/")
    if (prefixes.any { hostish.lowercase().startsWith(it) }) return "https://$hostish"
    return when (kind) {
        "whatsapp" -> {
            val digits = text.filter { it.isDigit() }
            val compact = text.replace("+", "").replace(" ", "").replace("-", "")
            if (digits.isNotEmpty() && digits == compact) "https://wa.me/$digits" else "https://wa.me/${text.trimStart('/')}"
        }
        "telegram" -> "https://t.me/${text.trimStart('/')}"
        "instagram" -> "https://instagram.com/${text.trimStart('/')}"
        else -> "https://$hostish"
    }
}
