package com.solanvpn.app.ui

data class SettingsHubCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val page: String,
)

object SettingsHub {
    val cards: List<SettingsHubCard> = listOf(
        SettingsHubCard("general", "عمومی", "زبان، تم، آیکون، ویجت، راهنما", "general"),
        SettingsHubCard("vpn", "تحریم‌شکن", "اتصال خودکار، ضد فیلتر، پینگ...", "vpnsettings"),
        SettingsHubCard("routes", "مسیرها", "کشورها · برنامه‌ها", "routes"),
        SettingsHubCard("hotspot", "هات‌اسپات", "خاموش", "hotspot"),
        SettingsHubCard("permissions", "دسترسی‌ها", "بررسی و دادن اجازه‌ها", "permissions"),
        SettingsHubCard("reports", "گزارش و درباره", "خطاها، نسخهٔ ۲.۰.۱۰", "reports"),
    )

    fun destination(id: String): String? = cards.firstOrNull { it.id == id }?.page

    fun hotspotSubtitle(on: Boolean): String = if (on) "روشن" else "خاموش"

    fun reportsSubtitle(version: String): String {
        val clean = version.ifBlank { "2.0.10" }
        return "خطاها، نسخهٔ $clean"
    }
}
