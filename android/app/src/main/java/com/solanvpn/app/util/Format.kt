package com.solanvpn.app.util

private val faDigits = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
private val arDigits = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

fun String.toFaDigits(): String {
    val language = com.solanvpn.app.ui.L10n.language
    if (language == "en") return this
    val digits = if (language == "ar") arDigits else faDigits
    return buildString(length) {
        for (ch in this@toFaDigits) {
            if (ch in '0'..'9') append(digits[ch - '0']) else append(ch)
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "%02d:%02d:%02d".format(h, m, s).toFaDigits()
}

fun formatCountdown(seconds: Long): CountdownParts {
    val left = seconds.coerceAtLeast(0L)
    val days = left / 86400
    val hours = (left % 86400) / 3600
    val minutes = (left % 3600) / 60
    val secs = left % 60
    return CountdownParts(days, hours, minutes, secs)
}

data class CountdownParts(val days: Long, val hours: Long, val minutes: Long, val seconds: Long) {
    fun fa(value: Long): String = "%02d".format(value).toFaDigits()
    val daysLabel: String get() = days.toString().toFaDigits()
}

fun formatTraffic(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L).toDouble()
    val (amount, unit) = when {
        value < 1024 -> value to "B"
        value < 1024 * 1024 -> value / 1024 to "KB"
        value < 1024 * 1024 * 1024 -> value / (1024 * 1024) to "MB"
        else -> value / (1024.0 * 1024 * 1024) to "GB"
    }
    val text = if (unit == "B") "%.0f".format(amount) else "%.1f".format(amount)
    return "$unit ${text.toFaDigits()}"
}

fun maskIp(raw: String?): String {
    val text = raw?.trim().orEmpty()
    val match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(text)
    if (match != null) return "${match.groupValues[1]}.**.**.${match.groupValues[4]}"
    return text
}

fun greetingFor(hour: Int): String = com.solanvpn.app.ui.L10n.tr(
    when (hour) {
        in 5..11 -> "صبح بخیر"
        in 12..16 -> "ظهر بخیر"
        in 17..20 -> "عصر بخیر"
        else -> "نیمه‌شب بخیر"
    },
)
