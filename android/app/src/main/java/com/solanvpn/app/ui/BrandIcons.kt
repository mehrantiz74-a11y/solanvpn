package com.solanvpn.app.ui

import com.solanvpn.app.R

data class BrandIcon(
    val id: String,
    val label: String,
    val colorRes: Int,
    val statusRes: Int,
    val alias: String,
    val mipmap: Int,
)

object BrandIcons {
    val all = listOf(
        BrandIcon("shield", "سپر صولان", R.drawable.icon_shield, R.drawable.ic_stat_shield, "LauncherShield", R.mipmap.ic_launcher_shield),
        BrandIcon("rocket", "موشک", R.drawable.icon_rocket, R.drawable.ic_stat_rocket, "LauncherRocket", R.mipmap.ic_launcher_rocket),
        BrandIcon("hooded", "هکر / سایه", R.drawable.icon_hooded, R.drawable.ic_stat_hooded, "LauncherHooded", R.mipmap.ic_launcher_hooded),
        BrandIcon("globe", "کره زمین", R.drawable.icon_globe, R.drawable.ic_stat_globe, "LauncherGlobe", R.mipmap.ic_launcher_globe),
        BrandIcon("bolt", "صاعقه", R.drawable.icon_bolt, R.drawable.ic_stat_bolt, "LauncherBolt", R.mipmap.ic_launcher_bolt),
        BrandIcon("mountain", "کوهستان", R.drawable.icon_mountain, R.drawable.ic_stat_mountain, "LauncherMountain", R.mipmap.ic_launcher_mountain),
        BrandIcon("s_ribbon", "نشان S", R.drawable.icon_s_ribbon, R.drawable.ic_stat_s_ribbon, "LauncherSRibbon", R.mipmap.ic_launcher_s_ribbon),
        BrandIcon("lock", "قفل امن", R.drawable.icon_lock, R.drawable.ic_stat_lock, "LauncherLock", R.mipmap.ic_launcher_lock),
        BrandIcon("cat", "گربه عینکی", R.drawable.icon_cat, R.drawable.ic_stat_cat, "LauncherCat", R.mipmap.ic_launcher_cat),
        BrandIcon("paper_plane", "موشک کاغذی", R.drawable.icon_paper_plane, R.drawable.ic_stat_paper_plane, "LauncherPaperPlane", R.mipmap.ic_launcher_paper_plane),
    )

    fun of(id: String): BrandIcon = all.firstOrNull { it.id == id } ?: all.first()

    fun colorRes(id: String): Int = of(id).colorRes

    fun statusRes(id: String): Int = of(id).statusRes
}
