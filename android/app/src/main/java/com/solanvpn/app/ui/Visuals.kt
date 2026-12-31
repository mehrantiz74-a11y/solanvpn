package com.solanvpn.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solanvpn.app.data.Account
import com.solanvpn.app.data.NewsItem
import com.solanvpn.app.util.formatTraffic
import com.solanvpn.app.util.toFaDigits
import com.solanvpn.app.util.usageSnapshot
import com.solanvpn.app.util.volumeTone
import com.solanvpn.app.vpn.VpnPhase
import java.time.Instant

@Composable
fun GlossIcon(icon: ImageVector, colors: List<Color>, size: Dp = 62.dp) {
    val shape = RoundedCornerShape(19.dp)
    val glow = colors.last()
    Box(
        Modifier
            .size(size)
            .shadow(14.dp, shape, ambientColor = glow.copy(alpha = 0.62f), spotColor = glow.copy(alpha = 0.78f))
            .clip(shape)
            .background(Brush.linearGradient(colors, start = Offset.Zero, end = Offset(240f, 260f)))
            .border(1.dp, Color.White.copy(alpha = 0.26f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawOval(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.06f), Color.Transparent),
                    center = Offset(this.size.width * 0.30f, this.size.height * 0.16f),
                    radius = this.size.minDimension * 0.78f,
                ),
                topLeft = Offset(-this.size.width * 0.12f, -this.size.height * 0.22f),
                size = androidx.compose.ui.geometry.Size(this.size.width * 0.96f, this.size.height * 0.64f),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f)),
                    startY = this.size.height * 0.55f,
                    endY = this.size.height,
                ),
            )
        }
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.44f))
    }
}

private data class OrbTone(val light: Color, val mid: Color, val deep: Color, val glow: Color)

private fun orbTone(phase: VpnPhase): OrbTone = when (phase) {
    VpnPhase.Connected -> OrbTone(Color(0xFFB8FFE4), Color(0xFF1FBF8A), Color(0xFF0B6B52), Color(0xFF2EE6A6))
    VpnPhase.Connecting, VpnPhase.Disconnecting -> OrbTone(Color(0xFFD7F4FF), Color(0xFF3D8BFF), Color(0xFF163A8A), Color(0xFF7DD3FC))
    VpnPhase.Error -> OrbTone(Color(0xFFFFD0C8), Color(0xFFE25B4A), Color(0xFF7A1E28), Color(0xFFFF7A6A))
    VpnPhase.Disconnected -> OrbTone(Color(0xFFE4DEFF), Color(0xFF6D63E8), Color(0xFF2A2468), Color(0xFF8F8CFF))
}

@Composable
fun ConnectOrb(phase: VpnPhase, onClick: () -> Unit) {
    val tone = orbTone(phase)
    val glow by animateColorAsState(tone.glow, tween(520), label = "orbGlow")
    val light by animateColorAsState(tone.light, tween(520), label = "orbLight")
    val mid by animateColorAsState(tone.mid, tween(520), label = "orbMid")
    val deep by animateColorAsState(tone.deep, tween(520), label = "orbDeep")
    val motion = rememberInfiniteTransition(label = "orb")
    val breath by motion.animateFloat(
        initialValue = 0.78f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val orbit by motion.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "orbit",
    )
    val lockPulse by motion.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
        label = "lock",
    )
    val busy = phase == VpnPhase.Connecting || phase == VpnPhase.Disconnecting
    val lock = when (phase) {
        VpnPhase.Connected -> Icons.Outlined.VerifiedUser
        VpnPhase.Connecting, VpnPhase.Disconnecting -> Icons.Outlined.LockOpen
        else -> Icons.Outlined.Lock
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.94f else 1f, tween(70), label = "orbPress")
    Box(
        Modifier
            .size(228.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(228.dp)) {
            val radius = size.minDimension * 0.30f
            val hub = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(glow.copy(alpha = 0.42f * breath), glow.copy(alpha = 0.12f), Color.Transparent),
                    center = hub,
                    radius = radius * 2.15f,
                ),
                radius = radius * 2.15f,
                center = hub,
            )
            drawCircle(
                color = glow.copy(alpha = 0.55f * breath),
                radius = radius * 1.16f,
                center = hub,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            if (busy) {
                rotate(orbit, hub) {
                    drawArc(
                        color = Color.White.copy(alpha = 0.9f),
                        startAngle = -20f,
                        sweepAngle = 78f,
                        useCenter = false,
                        topLeft = Offset(hub.x - radius * 1.16f, hub.y - radius * 1.16f),
                        size = androidx.compose.ui.geometry.Size(radius * 2.32f, radius * 2.32f),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(light, mid, deep),
                    center = Offset(hub.x - radius * 0.34f, hub.y - radius * 0.38f),
                    radius = radius * 1.45f,
                ),
                radius = radius,
                center = hub,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.08f), glow.copy(alpha = 0.38f)),
                    center = Offset(hub.x + radius * 0.42f, hub.y + radius * 0.48f),
                    radius = radius * 1.05f,
                ),
                radius = radius,
                center = hub,
            )
            drawOval(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.78f), Color.White.copy(alpha = 0.18f), Color.Transparent),
                    center = Offset(hub.x - radius * 0.28f, hub.y - radius * 0.42f),
                    radius = radius * 0.72f,
                ),
                topLeft = Offset(hub.x - radius * 0.72f, hub.y - radius * 0.78f),
                size = androidx.compose.ui.geometry.Size(radius * 0.92f, radius * 0.58f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.82f),
                radius = radius * 0.055f,
                center = Offset(hub.x + radius * 0.38f, hub.y + radius * 0.34f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.22f),
                radius = radius,
                center = hub,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Icon(
            lock,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .size(42.dp)
                .graphicsLayer {
                    val scale = if (busy) lockPulse else 1f
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}

fun phaseLabel(phase: VpnPhase): String = L10n.tr(
    when (phase) {
        VpnPhase.Connected -> "متصل"
        VpnPhase.Connecting -> "در حال اتصال"
        VpnPhase.Disconnecting -> "در حال قطع اتصال"
        VpnPhase.Error -> "اتصال برقرار نشد"
        VpnPhase.Disconnected -> "قطع است"
    },
)

@Composable
fun UsageCard(account: Account?, liveExtra: Long, updatedAt: Long, now: Long, offline: Boolean) {
    if (account == null) return
    val created = parseIso(account.createdAt)
    val expires = parseIso(account.expiresAt)
    val snap = usageSnapshot(
        limitBytes = account.trafficLimitBytes,
        usedBytes = account.usedBytes,
        liveExtraBytes = liveExtra,
        remainingDays = account.remainingDays,
        createdAtMillis = created,
        expiresAtMillis = expires,
        nowMillis = now,
        updatedAtMillis = updatedAt,
    )
    val tone = volumeTone(snap.usedPercent)
    val bar = when (tone) {
        "exhausted" -> Color(0xFFFF4D6D)
        "warning" -> Color(0xFFF5B942)
        else -> Color(0xFF2EE6A6)
    }
    Column(Modifier.fillMaxWidth().glass().padding(14.dp)) {
        Text(L10n.tr("اشتراک و مصرف"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            UsageBit(L10n.tr("حجم کل"), snap.totalBytes?.let { formatTraffic(it) } ?: L10n.tr("نامحدود"), Modifier.weight(1f))
            UsageBit(L10n.tr("حجم مصرف‌شده"), formatTraffic(snap.usedBytes), Modifier.weight(1f))
            UsageBit(L10n.tr("حجم باقی‌مانده"), snap.remainingBytes?.let { formatTraffic(it) } ?: L10n.tr("نامحدود"), Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(L10n.tr("درصد مصرف"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(snap.usedPercent?.let { L10n.tr("${it.toString().toFaDigits()}٪") } ?: L10n.tr("نامحدود"), color = bar, fontFamily = Vazir, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF243056))) {
            val ratio = ((snap.usedPercent ?: 0) / 100f).coerceIn(0f, 1f)
            if (snap.usedPercent != null) {
                Box(Modifier.fillMaxWidth(ratio).height(8.dp).background(bar))
            }
        }
        if (snap.exhausted) {
            Spacer(Modifier.height(6.dp))
            Text(L10n.tr("حجم اشتراک تمام شد"), color = Color(0xFFFF4D6D), fontFamily = Vazir, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(L10n.tr("روزهای باقی‌مانده ${snap.remainingDays.toString().toFaDigits()}"), color = Solan.text, fontFamily = Vazir, modifier = Modifier.weight(1f), fontSize = 13.sp)
            Text(
                L10n.tr("درصد زمان سپری‌شده ${snap.elapsedPercent?.let { "${it.toString().toFaDigits()}٪" } ?: "—"}"),
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF243056))) {
            val ratio = ((snap.elapsedPercent ?: 0) / 100f).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth(ratio).height(8.dp).background(Solan.accent))
        }
        if (offline || updatedAt > 0L) {
            Spacer(Modifier.height(8.dp))
            val stamp = if (updatedAt > 0L) formatStamp(updatedAt) else "—"
            Text(
                if (offline) L10n.tr("آخرین به‌روزرسانی: $stamp · دادهٔ ذخیره‌شده") else L10n.tr("آخرین به‌روزرسانی: $stamp"),
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun UsageBit(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = Solan.muted, fontFamily = Vazir, fontSize = 11.sp)
        Text(value, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    }
}

@Composable
fun AnnouncementBanner(items: List<NewsItem>, read: Set<Long>, unread: Int, onOpen: (Long) -> Unit) {
    if (items.isEmpty()) return
    val ordered = items.sortedWith(compareByDescending<NewsItem> { it.special }.thenByDescending { it.id }).take(3)
    Column(Modifier.fillMaxWidth().glass().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L10n.tr("اعلان‌ها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            val badgeText = UnreadBadge.format(unread)
            if (badgeText != null) {
                Text(badgeText, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFFFF4D6D)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        ordered.forEach { item ->
            val unreadItem = item.id !in read
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (item.special) Color(0x33F5B942) else Color(0x22151A2E))
                    .clickable { onOpen(item.id) }
                    .padding(10.dp),
            ) {
                Text(
                    (if (item.special) L10n.tr("اعلان ویژه · ") else "") + item.title + if (unreadItem) L10n.tr(" · خوانده‌نشده") else L10n.tr(" · خوانده‌شده"),
                    color = if (unreadItem) Solan.text else Solan.muted,
                    fontFamily = Vazir,
                    fontWeight = if (unreadItem) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 13.sp,
                )
                Text(item.body, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, maxLines = 2)
            }
        }
    }
}

private fun parseIso(value: String): Long {
    if (value.isBlank()) return 0L
    return try {
        Instant.parse(if (value.endsWith("Z") || value.contains("+")) value else value + "Z").toEpochMilli()
    } catch (_: Throwable) {
        0L
    }
}

private fun formatStamp(millis: Long): String {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val jalali = com.solanvpn.app.util.formatJalali(cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH))
    val clock = "%02d:%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE)).toFaDigits()
    return "$jalali $clock"
}

object UnreadBadge {
    fun format(count: Int): String? {
        if (count <= 0) return null
        return when (L10n.language) {
            "en" -> if (count == 1) "1 msg" else "$count msgs"
            "ar" -> "${count.toString().toFaDigits()} رسالة"
            else -> "${count.toString().toFaDigits()} پیام"
        }
    }
}
