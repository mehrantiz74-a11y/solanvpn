package com.solanvpn.app.ui

import com.solanvpn.app.BuildConfig
import com.solanvpn.app.util.toFaDigits

data class SettingsHubCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val page: String,
)

object SettingsHub {
    val cards: List<SettingsHubCard> = listOf(
        SettingsHubCard("general", "عمومی و ظاهر", "تم، زبان، آیکون، صفحهٔ اصلی", "general"),
        SettingsHubCard("vpn", "اتصال و تونل", "فیلتر اپ، پروتکل، DNS و اتصال خودکار", "vpnsettings"),
        SettingsHubCard("routes", "مسیرها و تحریم", "سایت‌های تحریمی و تفکیک ترافیک", "routes"),
        SettingsHubCard("hotspot", "اشتراک VPN روی هات‌اسپات", "پروکسی محلی، هات‌اسپات و راهنما", "hotspot"),
        SettingsHubCard("permissions", "مجوزها و ابزارها", "اعلان، ویجت، کاشی و پینگ شناور", "permissions"),
        SettingsHubCard("reports", "گزارش و درباره", reportsSubtitle(BuildConfig.VERSION_NAME), "reports"),
    )

    fun destination(id: String): String? = cards.firstOrNull { it.id == id }?.page

    fun hotspotSubtitle(active: Boolean): String = if (active) "روشن" else "خاموش"

    fun reportsSubtitle(version: String): String {
        val clean = version.ifBlank { BuildConfig.VERSION_NAME }
        return "خطاها، نسخهٔ $clean"
    }

    fun aboutTitle(version: String = BuildConfig.VERSION_NAME): String {
        val clean = version.ifBlank { BuildConfig.VERSION_NAME }
        return when (L10n.language) {
            "en" -> "SolanVPN · version $clean"
            "ar" -> "صولان في بي إن · الإصدار $clean"
            else -> "صولان وی‌پی‌ان · نسخهٔ ${clean.toFaDigits()}"
        }
    }
}
