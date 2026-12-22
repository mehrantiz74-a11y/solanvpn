package com.solanvpn.app.util

data class UsageSnapshot(
    val totalBytes: Long?,
    val usedBytes: Long,
    val remainingBytes: Long?,
    val usedPercent: Int?,
    val remainingDays: Int,
    val elapsedPercent: Int?,
    val exhausted: Boolean,
    val updatedAtMillis: Long,
)

fun usageSnapshot(
    limitBytes: Long?,
    usedBytes: Long,
    liveExtraBytes: Long,
    remainingDays: Int,
    createdAtMillis: Long,
    expiresAtMillis: Long,
    nowMillis: Long,
    updatedAtMillis: Long,
): UsageSnapshot {
    val used = (usedBytes + liveExtraBytes).coerceAtLeast(0L)
    val unlimited = limitBytes == null || limitBytes <= 0L
    val total = if (unlimited) null else limitBytes
    val remaining = total?.let { (it - used).coerceAtLeast(0L) }
    val percent = if (total == null || total == 0L) null else ((used * 100L) / total).toInt().coerceIn(0, 100)
    val elapsed = if (createdAtMillis <= 0L || expiresAtMillis <= createdAtMillis) {
        null
    } else {
        val span = expiresAtMillis - createdAtMillis
        val gone = (nowMillis - createdAtMillis).coerceIn(0L, span)
        ((gone * 100L) / span).toInt().coerceIn(0, 100)
    }
    return UsageSnapshot(
        totalBytes = total,
        usedBytes = used,
        remainingBytes = remaining,
        usedPercent = percent,
        remainingDays = remainingDays.coerceAtLeast(0),
        elapsedPercent = elapsed,
        exhausted = percent != null && percent >= 95,
        updatedAtMillis = updatedAtMillis,
    )
}

fun remainingFill(remaining: Long?, total: Long?): Float {
    if (total == null || total <= 0L) return 1f
    val left = (remaining ?: 0L).coerceAtLeast(0L)
    return (left.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
}

fun timeFill(remainingSeconds: Long, createdAtMillis: Long, expiresAtMillis: Long): Float {
    if (expiresAtMillis <= 0L) return 1f
    if (createdAtMillis <= 0L || expiresAtMillis <= createdAtMillis) {
        return if (remainingSeconds <= 0L) 0f else 1f
    }
    val span = expiresAtMillis - createdAtMillis
    return ((remainingSeconds.coerceAtLeast(0L) * 1000.0) / span.toDouble()).toFloat().coerceIn(0f, 1f)
}

fun formatOrbVolume(remainingBytes: Long?): String {
    if (remainingBytes == null) return com.solanvpn.app.ui.L10n.tr("نامحدود")
    val gb = remainingBytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return "${"%.1f".format(gb).replace('.', '/').toFaDigits()} ${com.solanvpn.app.ui.L10n.tr("گیگ")}"
    val mb = (remainingBytes / (1024.0 * 1024.0)).toInt()
    return "${mb.toString().toFaDigits()} ${com.solanvpn.app.ui.L10n.tr("مگ")}"
}

fun parseAccountMillis(value: String): Long {
    if (value.isBlank()) return 0L
    return try {
        java.time.Instant.parse(if (value.endsWith("Z") || value.contains("+")) value else value + "Z").toEpochMilli()
    } catch (_: Throwable) {
        0L
    }
}

fun deviceCapacityLabel(bound: Int, maxDevices: Int): String {
    val limit = maxDevices.coerceAtLeast(1)
    val kind = if (limit <= 1) "تک‌کاربره" else "چندکاربره"
    return com.solanvpn.app.ui.L10n.tr("${bound.toString().toFaDigits()} از ${limit.toString().toFaDigits()} دستگاه · $kind")
}

fun vpnPlanSummary(account: com.solanvpn.app.data.Account?): String {
    if (account == null) return "—"
    val plan = if (account.isGuest) com.solanvpn.app.ui.L10n.tr("مهمان") else account.username.ifBlank { com.solanvpn.app.ui.L10n.tr("اشتراک") }
    val days = if (account.expiresAt.isBlank()) {
        com.solanvpn.app.ui.L10n.tr("نامحدود")
    } else {
        "${account.remainingDays.toString().toFaDigits()} ${com.solanvpn.app.ui.L10n.tr("روز")}"
    }
    val remaining = when {
        account.unlimited || account.trafficLimitBytes == null -> null
        else -> (account.trafficLimitBytes - account.usedBytes).coerceAtLeast(0L)
    }
    val volume = if (remaining == null) {
        account.remainingLabel.ifBlank { com.solanvpn.app.ui.L10n.tr("نامحدود") }
    } else {
        val gb = remaining / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) "${"%.1f".format(gb).replace('.', '٫').toFaDigits()} ${com.solanvpn.app.ui.L10n.tr("گیگ")}"
        else formatOrbVolume(remaining)
    }
    return "$plan · $days · $volume"
}

fun vpnVolumeFill(account: com.solanvpn.app.data.Account?, liveExtra: Long): Float {
    if (account == null || account.unlimited || account.trafficLimitBytes == null) return 1f
    val remaining = (account.trafficLimitBytes - account.usedBytes - liveExtra).coerceAtLeast(0L)
    return remainingFill(remaining, account.trafficLimitBytes)
}

fun vpnDaysFill(account: com.solanvpn.app.data.Account?): Float {
    if (account == null || account.expiresAt.isBlank()) return 1f
    val created = parseAccountMillis(account.createdAt)
    val expires = parseAccountMillis(account.expiresAt)
    return timeFill(account.remainingSeconds, created, expires)
}

fun volumeTone(percent: Int?): String = when {
    percent == null -> "unlimited"
    percent >= 95 -> "exhausted"
    percent >= 75 -> "warning"
    else -> "ok"
}
