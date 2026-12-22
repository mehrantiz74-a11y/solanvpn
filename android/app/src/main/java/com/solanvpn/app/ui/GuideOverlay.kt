package com.solanvpn.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solanvpn.app.util.toFaDigits

private data class GuideStep(
    val title: String,
    val body: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val colors: List<Color>,
)

private val GUIDE_STEPS = listOf(
    GuideStep(
        "اتصال سریع (تحریم‌شکن)",
        "دکمه اتصال واقعی تونل را روشن می‌کند. دوباره بزن تا قطع شود. وضعیت متصل، در حال اتصال و قطع همان لحظه از سرویس VPN خوانده می‌شود.",
        Icons.Outlined.PowerSettingsNew,
        listOf(Color(0xFF3D6BFF), Color(0xFF7C5CFF)),
    ),
    GuideStep(
        "سرورها و انتخاب بهترین سرور",
        "کشورها گروه‌بندی شده‌اند. تست پینگ واقعی را اجرا کن و «انتخاب خودکار بهترین سرور» را بزن تا سریع‌ترین سرور پاسخ‌گو وصل شود.",
        Icons.Outlined.Public,
        listOf(Color(0xFF7A4DFF), Color(0xFFC09BFF)),
    ),
    GuideStep(
        "اشتراک و مصرف لحظه‌ای",
        "کره‌های حجم و زمان با مصرف واقعی خالی می‌شوند و شمارش معکوس روز، ساعت، دقیقه و ثانیه باقی‌مانده را نشان می‌دهد.",
        Icons.Outlined.WorkspacePremium,
        listOf(Color(0xFFFFB020), Color(0xFFFFD36A)),
    ),
    GuideStep(
        "اعلان‌های فوری و پشتیبانی",
        "خبر و هشدار تعمیرات مدیر همان لحظه می‌رسد. از واتساپ، تلگرام یا اینستاگرام پشتیبانی واقعی پنل را باز کن.",
        Icons.Outlined.Notifications,
        listOf(Color(0xFFFF8A3D), Color(0xFFFFC46A)),
    ),
    GuideStep(
        "ویجت، تم و تنظیمات",
        "ویجت صفحه اصلی را سنجاق کن، تم و زبان را عوض کن، و اگر وصل نشد گزارش خطا را برای پشتیبانی بفرست.",
        Icons.Outlined.Settings,
        listOf(Color(0xFF5B6CFF), Color(0xFF9AA6FF)),
    ),
)

const val GUIDE_STEP_COUNT = 5

@Composable
fun GuideOverlay(
    step: Int,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val index = step.coerceIn(0, GUIDE_STEPS.lastIndex)
    val current = GUIDE_STEPS[index]
    val last = index == GUIDE_STEPS.lastIndex
    Box(
        Modifier.fillMaxSize().background(Color(0xCC070A16)).clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(22.dp).glass(26.dp).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(L10n.tr("راهنمای صولان وی‌پی‌ان"), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            GlossIcon(current.icon, current.colors, 78.dp)
            Spacer(Modifier.height(14.dp))
            Text(L10n.tr(current.title), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(L10n.tr(current.body), color = Solan.muted, fontFamily = Vazir, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                GUIDE_STEPS.indices.forEach { dot ->
                    Box(
                        Modifier.size(if (dot == index) 10.dp else 8.dp).clip(CircleShape)
                            .background(if (dot == index) Solan.accent else Solan.stroke),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${(index + 1).toString().toFaDigits()} ${L10n.tr("از")} ${GUIDE_STEPS.size.toString().toFaDigits()}",
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (index > 0) {
                    Box(
                        Modifier.weight(1f).height(48.dp).glass(14.dp).clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(L10n.tr("قبلی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
                    }
                }
                Box(
                    Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(14.dp)).background(Solan.button).clickable(onClick = onNext),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(L10n.tr(if (last) "شروع" else "بعدی"), color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(L10n.tr("رد کردن"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable(onClick = onSkip).padding(8.dp))
        }
    }
}
