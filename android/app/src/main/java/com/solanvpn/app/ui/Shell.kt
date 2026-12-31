package com.solanvpn.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solanvpn.app.R
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.util.countryFlag
import com.solanvpn.app.util.fastestConfig
import com.solanvpn.app.util.formatCountdown
import com.solanvpn.app.util.groupServersByCountry
import com.solanvpn.app.util.matchesProtocol
import com.solanvpn.app.util.matchesServerQuery
import com.solanvpn.app.util.pingSignal
import com.solanvpn.app.util.protocolLabel
import com.solanvpn.app.util.sortCountryGroups
import com.solanvpn.app.util.formatDuration
import com.solanvpn.app.util.deviceCapacityLabel
import com.solanvpn.app.util.formatJalali
import com.solanvpn.app.util.formatJalaliLong
import com.solanvpn.app.util.formatOrbVolume
import com.solanvpn.app.util.formatTraffic
import com.solanvpn.app.util.greetingFor
import com.solanvpn.app.util.parseAccountMillis
import com.solanvpn.app.util.remainingFill
import com.solanvpn.app.util.timeFill
import com.solanvpn.app.util.vpnPlanSummary
import com.solanvpn.app.util.vpnVolumeFill
import com.solanvpn.app.util.vpnDaysFill
import com.solanvpn.app.util.toFaDigits
import com.solanvpn.app.util.usageSnapshot
import com.solanvpn.app.vpn.VpnPhase
import java.util.Calendar

data class ShellActions(
    val onTab: (Int) -> Unit,
    val onPage: (String) -> Unit,
    val onConnect: () -> Unit,
    val onDisconnect: () -> Unit,
    val onDnsConnect: () -> Unit,
    val onTest: () -> Unit,
    val onSmart: () -> Unit,
    val onCountryFastest: (String) -> Unit,
    val onServer: (Long) -> Unit,
    val onConnectServer: (Long) -> Unit,
    val onFavorite: (Long) -> Unit,
    val onFilter: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onLinkCode: () -> Unit,
    val onRevokeDevice: (Long) -> Unit,
    val onUnblockDevice: (Long) -> Unit,
    val onLogout: () -> Unit,
    val onAuto: (Boolean) -> Unit,
    val onSanctioned: (Boolean) -> Unit,
    val onLoadApps: () -> Unit,
    val onExclude: (String) -> Unit,
    val onAppQuery: (String) -> Unit,
    val onSystemApps: (Boolean) -> Unit,
    val onDns: (Long) -> Unit,
    val onPingDns: () -> Unit,
    val onBestDns: () -> Unit,
    val onOverlay: (Boolean) -> Unit,
    val onOverlaySeconds: (Int) -> Unit,
    val onOverlayHost: (String) -> Unit,
    val onHistoryFilter: (String) -> Unit,
    val onClearHistory: () -> Unit,
    val onSupportTopic: (String) -> Unit,
    val onSupportBody: (String) -> Unit,
    val onSendSupport: () -> Unit,
    val onOpenTicket: (Long) -> Unit,
    val onNewsSeen: () -> Unit,
    val onPurchase: () -> Unit,
    val onSupportLink: () -> Unit,
    val onCopy: (String) -> Unit,
    val onSaveApi: (String) -> Unit,
    val onApiDraft: (String) -> Unit,
    val onOpenNews: (Long) -> Unit,
    val onSocial: (String) -> Unit,
    val onBack: () -> Unit,
    val onExpandCountry: (String) -> Unit,
    val onReferralDraft: (String) -> Unit,
    val onApplyReferral: () -> Unit,
    val onReseller: () -> Unit,
    val onCrashAuto: (Boolean) -> Unit,
    val onCheckPermissions: () -> Unit,
    val onRequestNotifications: () -> Unit,
    val onRequestVpn: () -> Unit,
    val onRequestOverlay: () -> Unit,
    val onClearLogs: () -> Unit,
    val onSendLogs: () -> Unit,
    val onShareLogs: () -> Unit,
    val onLanguage: (String) -> Unit,
    val onTheme: (String) -> Unit,
    val onShowGuide: () -> Unit,
    val onPinWidget: () -> Unit,
    val onAddTile: () -> Unit,
    val onBootReconnect: (Boolean) -> Unit,
    val onFragment: (String) -> Unit,
    val onReconnectDrop: (Boolean) -> Unit,
    val onFailover: (Boolean) -> Unit,
    val onPingAlert: (Boolean) -> Unit,
    val onBlockAds: (Boolean) -> Unit,
    val onNotifyChrono: (Boolean) -> Unit,
    val onNotifySpeed: (Boolean) -> Unit,
    val onBrandIcon: (String) -> Unit,
    val onVpnSystemSettings: () -> Unit,
    val onHotspotProxy: (Boolean) -> Unit,
    val onRefreshHotspot: () -> Unit,
    val onOpenHotspotSettings: () -> Unit,
    val onStartLocalHotspot: () -> Unit,
    val onStopLocalHotspot: () -> Unit,
    val onHotspotAuto: (Boolean) -> Unit,
    val onHotspotAlwaysOn: (Boolean) -> Unit,
    val onHotspotPort: (String) -> Unit,
    val onCheckUpdate: () -> Unit = {},
    val onDownloadUpdate: () -> Unit = {},
    val onDismissBanner: () -> Unit = {},
)

@Composable
fun Shell(state: UiState, actions: ShellActions) {
    CosmicBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(Modifier.weight(1f)) {
                when (state.page) {
                    "dns" -> DnsPage(state, actions)
                    "ping" -> PingPage(state, actions)
                    "history" -> HistoryPage(state, actions)
                    "support" -> SupportPage(state, actions)
                    "filter" -> FilterPage(state, actions)
                    "news" -> NewsPage(state, actions)
                    "faq" -> FaqPage(state, actions)
                    "routes" -> RoutesPage(state, actions)
                    "vpnsettings" -> VpnSettingsPage(state, actions)
                    "hotspot" -> HotspotPage(state, actions)
                    "general" -> GeneralPage(state, actions)
                    "permissions" -> PermissionsPage(state, actions)
                    "logs" -> LogsPage(state, actions)
                    "about" -> AboutPage(actions)
                    "reports" -> ReportsPage(state, actions)
                    else -> when (state.tab) {
                        0 -> VpnTab(state, actions)
                        1 -> HomeTab(state, actions)
                        2 -> ServersTab(state, actions)
                        3 -> SubscriptionTab(state, actions)
                        else -> SettingsTab(state, actions)
                    }
                }
            }
            if (state.page == "tabs") BottomBar(state.tab, actions.onTab)
            state.error?.let {
                Text(
                    L10n.tr(it),
                    color = Solan.danger,
                    fontFamily = Vazir,
                    modifier = Modifier.fillMaxWidth().clickable { actions.onDismissBanner() }.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            state.info?.let {
                Text(
                    L10n.tr(it),
                    color = Solan.green,
                    fontFamily = Vazir,
                    modifier = Modifier.fillMaxWidth().clickable { actions.onDismissBanner() }.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun BottomBar(tab: Int, onTab: (Int) -> Unit) {
    val items = listOf(
        L10n.tr("خانه") to Icons.Outlined.Home,
        L10n.tr("تحریم‌شکن") to Icons.Outlined.Shield,
        L10n.tr("سرورها") to Icons.Outlined.Public,
        L10n.tr("اشتراک") to Icons.Outlined.WorkspacePremium,
        L10n.tr("تنظیمات") to Icons.Outlined.Settings,
    )
    NavigationBar(containerColor = Solan.palette.nav) {
        items.forEachIndexed { index, item ->
            NavigationBarItem(
                selected = tab == index,
                onClick = { onTab(index) },
                icon = { Icon(item.second, contentDescription = item.first) },
                label = { Text(L10n.tr(item.first), fontFamily = Vazir, fontSize = 11.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Solan.accent,
                    selectedTextColor = Solan.accent,
                    unselectedIconColor = Solan.muted,
                    unselectedTextColor = Solan.muted,
                    indicatorColor = Color(0x332A3358),
                ),
            )
        }
    }
}

@Composable
private fun HomeTab(state: UiState, actions: ShellActions) {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val account = state.account
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(BrandIcons.colorRes(state.brandIcon)), null, Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("${greetingFor(hour)}، ${account?.username.orEmpty()}"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.app_name), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            }
            Pill(if (account?.isActive == true) L10n.tr("فعال") else L10n.tr("غیرفعال"), if (account?.isActive == true) Solan.green else Solan.danger)
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().glass().clickable {
                if (state.phase == VpnPhase.Connected || state.phase == VpnPhase.Connecting || state.phase == VpnPhase.Disconnecting) actions.onDisconnect()
                else actions.onConnect()
            }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlossIcon(
                if (state.phase == VpnPhase.Connected) Icons.Outlined.Shield else Icons.Outlined.PowerSettingsNew,
                if (state.phase == VpnPhase.Connected) listOf(Color(0xFF149E78), Color(0xFF3DDCFF)) else listOf(Color(0xFF3D6BFF), Color(0xFF7C5CFF)),
                62.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("تحریم‌شکن"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                Text(statusLabel(state.phase), color = if (state.phase == VpnPhase.Connected) Solan.green else Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                if (state.phase == VpnPhase.Error && state.vpnMessage.isNotBlank()) {
                    Text(L10n.tr(state.vpnMessage), color = Solan.danger, fontFamily = Vazir, fontSize = 12.sp)
                }
            }
            Text(L10n.tr("صفحه اتصال"), color = Solan.accent, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.clickable { actions.onTab(0) })
        }
        Spacer(Modifier.height(12.dp))
        val liveExtra = state.unflushedBytes
        UsageCard(state.account, liveExtra, state.accountFetchedAt, state.now, offline = state.offlineMode)
        Spacer(Modifier.height(12.dp))
        if (state.updateInfo != null) {
            UpdateBanner(state, actions)
            Spacer(Modifier.height(12.dp))
        }
        AnnouncementBanner(state.news, state.readNews, state.unread) { id -> actions.onOpenNews(id) }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(horizontal = 8.dp, vertical = 14.dp)) {
            val tools = listOf(
                L10n.tr("صولان DNS") to "dns",
                L10n.tr("پینگ روی صفحه") to "ping",
                L10n.tr("هات‌اسپات VPN") to "hotspot",
                L10n.tr("تاریخچه") to "history",
                L10n.tr("تست شبکه") to "test",
                L10n.tr("سرورها") to "servers",
                L10n.tr("فیلتر برنامه‌ها") to "filter",
                L10n.tr("دستگاه‌ها") to "sub",
                L10n.tr("خرید و تمدید") to "buy",
                L10n.tr("اشتراک") to "plan",
                L10n.tr("تنظیمات اتصال") to "vpnsettings",
                L10n.tr("سایت‌های تحریمی") to "routes",
                L10n.tr("واتساپ") to "whatsapp",
                L10n.tr("تلگرام") to "tg",
                L10n.tr("اینستاگرام") to "instagram",
                L10n.tr("تنظیمات") to "settings",
                L10n.tr("سوالات متداول") to "faq",
                L10n.tr("معرفی به دوستان") to "refer",
            )
            tools.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { (label, target) ->
                        Column(
                            Modifier.weight(1f).height(112.dp).clickable {
                                when (target) {
                                    "servers", "test" -> {
                                        actions.onTab(2)
                                        if (target == "test") actions.onTest()
                                    }
                                    "sub", "plan", "refer" -> actions.onTab(3)
                                    "buy" -> actions.onPurchase()
                                    "settings" -> actions.onTab(4)
                                    "whatsapp", "tg", "instagram" -> actions.onSocial(if (target == "tg") "telegram" else target)
                                    "news" -> actions.onPage("news")
                                    else -> actions.onPage(target)
                                }
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            GlossIcon(toolIcon(target), toolColors(target), 62.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(L10n.tr(label), color = Solan.text, fontFamily = Vazir, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 2)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().glass().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (account?.expiresAt.isNullOrBlank()) L10n.tr("نامحدود") else L10n.tr("${(account?.remainingDays ?: 0).toString().toFaDigits()} روز"),
                color = Solan.text,
                fontFamily = Vazir,
            )
            Text(account?.remainingLabel?.ifBlank { L10n.tr("نامحدود") } ?: "—", color = Solan.accent, fontFamily = Vazir)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun VpnTab(state: UiState, actions: ShellActions) {
    val connected = state.phase == VpnPhase.Connected
    val elapsed = if (connected && state.since > 0L) android.os.SystemClock.elapsedRealtime() - state.since else 0L
    val server = state.servers.firstOrNull { it.id == state.selectedServerId }
    val liveExtra = state.unflushedBytes
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painterResource(BrandIcons.colorRes(state.brandIcon)),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("صولان وی‌پی‌ان"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                Text(state.account?.username.orEmpty(), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Pill(if (state.account?.isActive == true) L10n.tr("فعال") else L10n.tr("غیرفعال"), if (state.account?.isActive == true) Solan.green else Solan.danger)
        }
        Spacer(Modifier.height(18.dp))
        ConnectOrb(state.phase) {
            if (state.phase == VpnPhase.Connected || state.phase == VpnPhase.Connecting || state.phase == VpnPhase.Disconnecting) actions.onDisconnect()
            else actions.onConnect()
        }
        Spacer(Modifier.height(12.dp))
        val capsule = when (state.phase) {
            VpnPhase.Connected -> L10n.tr("متصل است")
            VpnPhase.Connecting -> L10n.tr("در حال اتصال...")
            VpnPhase.Disconnecting -> L10n.tr("در حال قطع اتصال")
            VpnPhase.Error -> L10n.tr("اتصال برقرار نشد")
            VpnPhase.Disconnected -> L10n.tr("قطع است")
        }
        Text(
            "• $capsule",
            color = if (connected) Solan.green else if (state.phase == VpnPhase.Error) Solan.danger else Solan.text,
            fontFamily = Vazir,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xCC101522)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            L10n.tr(if (connected || state.phase == VpnPhase.Connecting || state.phase == VpnPhase.Disconnecting) "برای قطع اتصال روی دکمه بزن" else "برای اتصال روی دکمه بزن"),
            color = Solan.muted,
            fontFamily = Vazir,
            fontSize = 13.sp,
        )
        if (state.phase == VpnPhase.Error && state.vpnMessage.isNotBlank()) {
            Text(L10n.tr(state.vpnMessage), color = Solan.danger, fontFamily = Vazir, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        if (connected) {
            Spacer(Modifier.height(6.dp))
            Text(formatDuration(elapsed), color = Solan.text, fontFamily = Vazir, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("↓ ${formatTraffic(state.down)}   ↑ ${formatTraffic(state.up)}", color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().glass().clickable { actions.onTab(2) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlossIcon(Icons.Outlined.Public, listOf(Color(0xFF2F6BFF), Color(0xFF7DD3FC)), 46.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("سرور"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                Text(
                    if (state.smart) L10n.tr("هوشمند") else server?.name ?: L10n.tr("انتخاب سرور"),
                    color = Solan.text,
                    fontFamily = Vazir,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text("<", color = Solan.muted, fontFamily = Vazir, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        if (state.testing) {
            Spacer(Modifier.height(6.dp))
            Text(pingProgress(state), color = Solan.accent, fontFamily = Vazir, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(112.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VpnQuickCard(L10n.tr("پشتیبانی"), Icons.Outlined.SupportAgent, listOf(Color(0xFF2AA7FF), Color(0xFF6AD0FF)), Modifier.weight(1f)) { actions.onPage("support") }
            VpnQuickCard(L10n.tr("هات‌اسپات"), Icons.Outlined.WifiTethering, listOf(Color(0xFF0F9F8A), Color(0xFF5BE0C8)), Modifier.weight(1f)) { actions.onPage("hotspot") }
            VpnQuickCard(L10n.tr("اعلان‌ها"), Icons.Outlined.Notifications, listOf(Color(0xFFFF8A3D), Color(0xFFFFC46A)), Modifier.weight(1f), badge = UnreadBadge.format(state.unread)) { actions.onPage("news") }
        }
        Spacer(Modifier.height(12.dp))
        VpnPlanCard(state, liveExtra) { actions.onTab(3) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun VpnQuickCard(label: String, icon: ImageVector, colors: List<Color>, modifier: Modifier, badge: String? = null, onClick: () -> Unit) {
    Box(modifier.fillMaxSize().glass(18.dp).clickable(onClick = onClick)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GlossIcon(icon, colors, 42.dp)
            Spacer(Modifier.height(8.dp))
            Text(label, color = Solan.text, fontFamily = Vazir, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (!badge.isNullOrBlank()) {
            Text(
                badge,
                color = Color.White,
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFFF3B5C))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun VpnPlanCard(state: UiState, liveExtra: Long, onClick: () -> Unit) {
    val account = state.account
    val volumeFill = vpnVolumeFill(account, liveExtra)
    val daysFill = vpnDaysFill(account)
    val volumeColor = when {
        volumeFill <= 0.05f -> Color(0xFFFF5A6A)
        volumeFill <= 0.25f -> Color(0xFFFFB020)
        else -> Color(0xFF2EE6A6)
    }
    val daysColor = when {
        daysFill <= 0.05f -> Color(0xFFFF5A6A)
        daysFill <= 0.2f -> Color(0xFFFFB020)
        else -> Color(0xFF6D7CFF)
    }
    Column(Modifier.fillMaxWidth().glass().clickable(onClick = onClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlossIcon(Icons.Outlined.WorkspacePremium, listOf(Color(0xFF149E78), Color(0xFF5BE0B0)), 46.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                vpnPlanSummary(account),
                color = Solan.text,
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("<", color = Solan.muted, fontFamily = Vazir, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VpnMeter(volumeFill, volumeColor, Modifier.weight(1f))
            VpnMeter(daysFill, daysColor, Modifier.weight(1f))
        }
    }
}

@Composable
private fun VpnMeter(fill: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF243056))) {
        Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).height(8.dp).background(color))
    }
}

@Composable
private fun ServersTab(state: UiState, actions: ShellActions) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("ping") }
    LaunchedEffect(state.testing) {
        if (state.testing) sort = "ping"
    }
    val filtered = state.servers.filter { node -> matchesServerQuery(node, query) }
    val groups = sortCountryGroups(groupServersByCountry(filtered, state.pings), sort)
    val countries = state.servers.map { it.countryCode }.filter { it.isNotBlank() }.distinct().size
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().glass().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF243056))
                    .clickable(enabled = !state.busy) { actions.onRefresh() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = Solan.accent,
                    )
                } else {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = L10n.tr("رفرش سرورها"),
                        tint = Solan.text,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    L10n.tr(if (state.busy) "در حال به‌روزرسانی" else "رفرش سرورها"),
                    color = Solan.text,
                    fontFamily = Vazir,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(phaseLabel(state.phase), color = if (state.phase == VpnPhase.Connected) Solan.green else Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                Text(
                    L10n.tr("${state.servers.size.toString().toFaDigits()} کانفیگ · ${countries.toString().toFaDigits()} کشور"),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        androidx.compose.material3.OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(L10n.tr("جست‌وجوی سرور، کشور یا برچسب"), fontFamily = Vazir) },
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        ChipRow(
            listOf("ping" to L10n.tr("کمترین پینگ"), "configs" to L10n.tr("بیشترین کانفیگ")),
            sort,
        ) { sort = it }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.testing) pingProgress(state) else L10n.tr("پینگ واقعی هر کشور"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Text(L10n.tr("تست"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable { actions.onTest() })
        }
        Spacer(Modifier.height(8.dp))
        MiniCard(L10n.tr("انتخاب خودکار بهترین سرور"), Modifier.fillMaxWidth(), actions.onSmart)
        Spacer(Modifier.height(8.dp))
        if (groups.isEmpty()) {
            Text(
                when (state.serverFilter) {
                    "recommended" -> L10n.tr("سرور پیشنهادی در پنل علامت نخورده است")
                    "fav" -> L10n.tr("سرور علاقه‌مندی ذخیره نشده است")
                    else -> L10n.tr("سروری با این فیلتر پیدا نشد")
                },
                color = Solan.muted,
                fontFamily = Vazir,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups, key = { it.code }) { group ->
                CountryCard(
                    group = group,
                    expanded = state.expandedCountry == group.code,
                    state = state,
                    actions = actions,
                    onToggle = { actions.onExpandCountry(group.code) },
                    onFastest = { actions.onCountryFastest(group.code) },
                )
            }
        }
    }
}

@Composable
private fun ChipRow(items: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (id, label) ->
            Text(
                label,
                color = if (selected == id) Color.White else Solan.muted,
                fontFamily = Vazir,
                fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(16.dp))
                    .background(if (selected == id) Color(0xFF2F6BFF) else Color(0xFF1A2036))
                    .clickable { onSelect(id) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun CountryCard(
    group: com.solanvpn.app.util.CountryGroup,
    expanded: Boolean,
    state: UiState,
    actions: ShellActions,
    onToggle: () -> Unit,
    onFastest: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().glass(16.dp).clickable(onClick = onToggle).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(countryFlag(group.code), fontSize = 22.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(group.name, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                Text(
                    L10n.tr("${group.serverCount.toString().toFaDigits()} سرور · ${group.configs.size.toString().toFaDigits()} کانفیگ"),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                )
            }
            PingBadge(group.bestPing, group.pingMeasured)
            Spacer(Modifier.width(8.dp))
            Text(if (expanded) "⌄" else "‹", color = Solan.muted, fontSize = 18.sp)
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            val fastest = fastestConfig(group, state.pings)
            Text(
                if (fastest != null) L10n.tr("اتصال به سریع‌ترین کانفیگ این کشور") else L10n.tr("تست پینگ و اتصال به سریع‌ترین کانفیگ این کشور"),
                color = Solan.accent,
                fontFamily = Vazir,
                fontSize = 12.sp,
                modifier = Modifier.clickable(onClick = onFastest).padding(vertical = 4.dp),
            )
            group.configs.forEach { node -> ServerCard(node, state, actions) }
        }
    }
}

@Composable
private fun PingBadge(bestPing: Int?, measured: Boolean) {
    val label = when {
        !measured || bestPing == null -> L10n.tr("تست نشده")
        bestPing < 0 -> L10n.tr("قطع")
        else -> "${bestPing.toString().toFaDigits()} ms"
    }
    val tone = when {
        !measured || bestPing == null -> Solan.muted
        bestPing < 0 -> Solan.danger
        bestPing <= 150 -> Solan.green
        else -> Color(0xFFF5B942)
    }
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(tone.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bars = pingSignal(bestPing, measured)
        if (bars.isNotBlank()) {
            Text(bars, color = tone, fontSize = 10.sp)
            Spacer(Modifier.width(4.dp))
        }
        Text(label, color = tone, fontFamily = Vazir, fontSize = 12.sp)
    }
}

@Composable
private fun ServerCard(node: ServerNode, state: UiState, actions: ShellActions) {
    val ping = state.pings[node.id]
    Row(Modifier.fillMaxWidth().glass(16.dp).clickable { actions.onServer(node.id) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 36.dp, height = 26.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF243056)), contentAlignment = Alignment.Center) {
            Text(flagEmoji(node.countryCode), fontSize = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(node.name, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
            }
            Text(listOf(node.countryName, node.operatorTag, node.protocol).filter { it.isNotBlank() }.joinToString(" · "), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        Text(
            when {
                ping == null -> "—"
                ping < 0 -> L10n.tr("قطع")
                else -> "${ping.toString().toFaDigits()} ms"
            },
            color = if (ping != null && ping in 0..150) Solan.green else Solan.muted,
            fontFamily = Vazir,
            fontSize = 12.sp,
        )
        Icon(
            if (node.id in state.favorites) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
            null,
            tint = Solan.accent,
            modifier = Modifier.padding(start = 8.dp).clickable { actions.onFavorite(node.id) },
        )
    }
}

@Composable
private fun SubscriptionTab(state: UiState, actions: ShellActions) {
    val account = state.account
    val parts = formatCountdown(state.countdownSeconds)
    val created = parseAccountMillis(account?.createdAt.orEmpty())
    val expires = parseAccountMillis(account?.expiresAt.orEmpty())
    val liveExtra = state.unflushedBytes
    val snap = usageSnapshot(
        limitBytes = account?.trafficLimitBytes,
        usedBytes = account?.usedBytes ?: 0L,
        liveExtraBytes = liveExtra,
        remainingDays = account?.remainingDays ?: 0,
        createdAtMillis = created,
        expiresAtMillis = expires,
        nowMillis = state.now,
        updatedAtMillis = state.accountFetchedAt,
    )
    val expiryParts = account?.expiresAt?.take(10)?.split("-")?.mapNotNull { it.toIntOrNull() }
    val jalali = if (expiryParts != null && expiryParts.size == 3) formatJalaliLong(expiryParts[0], expiryParts[1], expiryParts[2]) else L10n.tr("بدون تاریخ انقضا")
    val daysLeft = if (account?.expiresAt.isNullOrBlank()) L10n.tr("اشتراک نامحدود") else L10n.tr("${(state.countdownSeconds / 86400).toString().toFaDigits()} روز تا پایان اشتراک")
    val status = when {
        account?.isGuest == true -> L10n.tr("مهمان")
        account?.status == "expired" -> L10n.tr("منقضی")
        account?.status == "limited" -> L10n.tr("حجم تمام")
        account?.status == "disabled" -> L10n.tr("غیرفعال")
        else -> L10n.tr("فعال")
    }
    val bound = state.devices.count { it.active }
    val maxDevices = (account?.maxDevices ?: 1).coerceAtLeast(1)
    val capacity = (bound.toFloat() / maxDevices.toFloat()).coerceIn(0f, 1f)
    val maxUsed = state.devices.maxOfOrNull { it.usedBytes }?.coerceAtLeast(1L) ?: 1L
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("اشتراک من"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    Text(daysLeft, color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
                }
                Pill(status, if (status == L10n.tr("فعال")) Solan.green else Solan.accent)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                LiquidGauge(
                    fill = remainingFill(snap.remainingBytes, snap.totalBytes),
                    value = formatOrbVolume(snap.remainingBytes),
                    caption = L10n.tr("حجم باقیمانده"),
                    deep = Color(0xFF1D4ED8),
                    bright = Color(0xFF7DD3FC),
                    modifier = Modifier.weight(1f),
                )
                LiquidGauge(
                    fill = timeFill(state.countdownSeconds, created, expires),
                    value = if (account?.expiresAt.isNullOrBlank()) L10n.tr("نامحدود") else (state.countdownSeconds / 86400).toString().toFaDigits(),
                    caption = L10n.tr("زمان باقیمانده"),
                    deep = Color(0xFF6D28D9),
                    bright = Color(0xFFC4B5FD),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CountPill(parts.daysLabel, L10n.tr("روز"), Modifier.weight(1f))
                CountPill(parts.fa(parts.hours), L10n.tr("ساعت"), Modifier.weight(1f))
                CountPill(parts.fa(parts.minutes), L10n.tr("دقیقه"), Modifier.weight(1f))
                CountPill(parts.fa(parts.seconds), L10n.tr("ثانیه"), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text(jalali, color = Solan.muted, fontFamily = Vazir, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(12.dp))
        UsageCard(account, liveExtra, state.accountFetchedAt, state.now, offline = state.offlineMode)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("کد معرف"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(L10n.tr("کد نمایندگی که صولان وی‌پی‌ان را معرفی کرده؛ فقط یک بار ثبت می‌شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
                }
                GlossIcon(Icons.Outlined.CardGiftcard, listOf(Color(0xFF7C3AED), Color(0xFFE879F9)), 52.dp)
            }
            Spacer(Modifier.height(10.dp))
            if (account?.referred == true) {
                Text(L10n.tr("کد معرف این حساب قبلاً ثبت شده است."), color = Solan.green, fontFamily = Vazir)
            } else {
                androidx.compose.material3.OutlinedTextField(
                    value = state.referralDraft,
                    onValueChange = actions.onReferralDraft,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(L10n.tr("مثلاً AG12345"), fontFamily = Vazir) },
                    singleLine = true,
                )
                Spacer(Modifier.height(10.dp))
                GradientButton(L10n.tr("ثبت کد معرف"), onClick = actions.onApplyReferral)
            }
            if (!account?.referralCode.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(L10n.tr("کد معرف شما: ${account?.referralCode}"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.clickable { actions.onCopy(account?.referralCode.orEmpty()) })
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("نمایندگی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(L10n.tr("با معرفی صولان وی‌پی‌ان پورسانت بگیر و زیرمجموعه داشته باش."), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
                }
                GlossIcon(Icons.Outlined.Groups, listOf(Color(0xFF059669), Color(0xFF34D399)), 52.dp)
            }
            Spacer(Modifier.height(12.dp))
            GradientButton(L10n.tr("درخواست نمایندگی"), onClick = actions.onReseller)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().glass().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF1A2036)).clickable {
                    val key = account?.subscriptionKey.orEmpty()
                    if (key.isNotBlank()) actions.onCopy(key)
                }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.ContentCopy, null, tint = Solan.text, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(L10n.tr("کپی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(L10n.tr("کلید اشتراک"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                Text(account?.subscriptionKey?.ifBlank { "—" } ?: "—", color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.Key, null, tint = Solan.accent)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(16.dp)).background(Solan.button).clickable(onClick = actions.onPurchase),
                contentAlignment = Alignment.Center,
            ) {
                Text(L10n.tr("خرید یا تمدید"), color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.weight(1f).height(52.dp).glass(16.dp).clickable { actions.onPage("support") },
                contentAlignment = Alignment.Center,
            ) {
                Text(L10n.tr("پشتیبانی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("دستگاه‌های این اشتراک"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(deviceCapacityLabel(bound, maxDevices), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
                }
                GlossIcon(Icons.Outlined.Devices, listOf(Color(0xFF4F46E5), Color(0xFF818CF8)), 52.dp)
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF243056))) {
                Box(
                    Modifier.fillMaxWidth(capacity).height(8.dp).background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFF5B942), Color(0xFFFF4D6D))),
                    ),
                )
            }
            Spacer(Modifier.height(10.dp))
            state.devices.forEach { device ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).glass(14.dp).padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(device.model.ifBlank { L10n.tr("دستگاه") }, color = Solan.text, fontFamily = Vazir, maxLines = 1)
                            val seen = deviceSeenLabel(device.lastSeen)
                            Text(
                                L10n.tr("اندروید ${device.osVersion.ifBlank { "—" }} · نسخه ${device.appVersion.ifBlank { "—" }} · $seen"),
                                color = Solan.muted,
                                fontFamily = Vazir,
                                fontSize = 12.sp,
                            )
                        }
                        if (device.deviceId == state.deviceId) Pill(L10n.tr("این گوشی"), Solan.accent)
                        if (device.primary) {
                            Spacer(Modifier.width(6.dp))
                            Pill(L10n.tr("اصلی"), Color(0xFFF5B942))
                        }
                        if (!device.active) {
                            Spacer(Modifier.width(6.dp))
                            Pill(L10n.tr("مسدود"), Solan.danger)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (device.active) {
                        Text(
                            L10n.tr("اخراج"),
                            color = Color.White,
                            fontFamily = Vazir,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFFE23B4A)).clickable { actions.onRevokeDevice(device.id) }.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    } else {
                        Text(
                            L10n.tr("رفع مسدودیت"),
                            color = Color.White,
                            fontFamily = Vazir,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF149E78)).clickable { actions.onUnblockDevice(device.id) }.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(L10n.tr("${formatTraffic(device.usedBytes)} مصرف"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF243056))) {
                        val ratio = (device.usedBytes.toFloat() / maxUsed.toFloat()).coerceIn(0f, 1f)
                        Box(Modifier.fillMaxWidth(ratio).height(6.dp).background(Solan.accent))
                    }
                }
            }
            if (state.devices.isEmpty()) {
                Text(L10n.tr("دستگاه فعالی از سرور دریافت نشد."), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            GradientButton(L10n.tr("+ افزودن دستگاه با کد"), onClick = actions.onLinkCode)
            if (state.linkCode.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().glass(14.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(L10n.tr("کد اتصال: ${state.linkCode.toFaDigits()}"), color = Solan.green, fontFamily = Vazir, modifier = Modifier.weight(1f))
                    Text(L10n.tr("کپی"), color = Solan.accent, fontFamily = Vazir, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { actions.onCopy(state.linkCode) })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().glass(16.dp).clickable(onClick = actions.onLogout).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.Logout, null, tint = Solan.text)
            Spacer(Modifier.width(8.dp))
            Text(L10n.tr("خروج از حساب در این گوشی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun CountPill(value: String, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x332EE6A6)).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, color = Solan.muted, fontFamily = Vazir, fontSize = 11.sp)
    }
}

private fun deviceSeenLabel(raw: String): String {
    val parts = raw.take(10).split("-").mapNotNull { it.toIntOrNull() }
    return if (parts.size == 3) formatJalali(parts[0], parts[1], parts[2]) else "—"
}

@Composable
private fun SettingsTab(state: UiState, actions: ShellActions) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty().ifBlank { com.solanvpn.app.BuildConfig.VERSION_NAME }
    }
    val hotspotOn = state.lanShareOn() || state.localHotspotOn
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            L10n.tr("تنظیمات"),
            color = Solan.text,
            fontFamily = Vazir,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp),
            textAlign = TextAlign.Center,
        )
        SettingsHub.cards.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { card ->
                    val subtitle = when (card.id) {
                        "hotspot" -> SettingsHub.hotspotSubtitle(hotspotOn)
                        "reports" -> SettingsHub.reportsSubtitle(version)
                        else -> card.subtitle
                    }
                    SettingsHubTile(card, subtitle, Modifier.weight(1f)) { actions.onPage(card.page) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(
            Modifier.fillMaxWidth().height(92.dp).glass(22.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.PowerSettingsNew, null, tint = Color(0xFF4C8DFF), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("میان‌بُر: اتصال خودکار"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    L10n.tr("بعد از روشن شدن گوشی، اگر قبلش وصل بودی دوباره وصل می‌شود"),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                )
            }
            Switch(checked = state.bootReconnect, onCheckedChange = actions.onBootReconnect)
        }
        Spacer(Modifier.height(12.dp))
        AppUpdateCard(state, version, actions)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingsHubTile(card: SettingsHubCard, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    val glow = when (card.id) {
        "general" -> Color(0xFF4C6BFF)
        "vpn" -> Color(0xFF8B5CFF)
        "routes" -> Color(0xFF22D3EE)
        "hotspot" -> Color(0xFF34D399)
        "permissions" -> Color(0xFFF5B942)
        else -> Color(0xFFFF6B9A)
    }
    val icon = when (card.id) {
        "general" -> Icons.Outlined.Settings
        "vpn" -> Icons.Outlined.Shield
        "routes" -> Icons.Outlined.Public
        "hotspot" -> Icons.Outlined.WifiTethering
        "permissions" -> Icons.Outlined.Lock
        else -> Icons.Outlined.Info
    }
    Box(
        modifier.height(148.dp).glass(22.dp).clickable(onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.38f), Color.Transparent),
                    center = Offset(28f, 24f),
                    radius = 220f,
                ),
            ),
        )
        Box(
            Modifier.align(Alignment.TopStart).padding(12.dp).size(36.dp).clip(RoundedCornerShape(12.dp)).background(glow.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = L10n.tr(card.title), tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Text(L10n.tr(card.title), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(L10n.tr(subtitle), color = Solan.muted, fontFamily = Vazir, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BrandIconPicker(selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BrandIcons.all.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { icon ->
                    val active = icon.id == selected
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .border(if (active) 2.dp else 1.dp, if (active) Solan.accent else Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                            .clickable { onSelect(icon.id) }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(
                            painterResource(icon.colorRes),
                            contentDescription = L10n.tr(icon.label),
                            modifier = Modifier.size(58.dp).clip(RoundedCornerShape(14.dp)),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(L10n.tr(icon.label), color = if (active) Solan.text else Solan.muted, fontFamily = Vazir, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun VpnToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(L10n.tr(title), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(L10n.tr(hint), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun HotspotPage(state: UiState, actions: ShellActions) {
    LaunchedEffect(state.phase, state.hotspotProxyEnabled, state.localHotspotOn) {
        while (true) {
            actions.onRefreshHotspot()
            kotlinx.coroutines.delay(2000)
        }
    }
    val vpnOn = state.phase == VpnPhase.Connected
    val sharingOn = state.lanShareOn()
    val sharing = sharingOn && vpnOn && state.hotspotHttpOpen && state.hotspotSocksOpen
    var hidePassword by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf("telegram") }
    var customPort by remember { mutableStateOf("") }
    val host = state.hotspotIp.ifBlank { "—" }
    val port = state.hotspotPort.toString()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(Color(0x332A3358)).clickable(onClick = actions.onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = L10n.tr("بازگشت"), tint = Solan.text)
            }
            Text(
                L10n.tr("هات‌اسپات"),
                color = Solan.text,
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
            GlossIcon(Icons.Outlined.WifiTethering, listOf(Color(0xFF0F9F8A), Color(0xFF5BE0C8)), 42.dp)
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(168.dp).clickable { actions.onHotspotProxy(!state.hotspotProxyEnabled) }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val rings = listOf(0.98f, 0.74f, 0.52f)
                    rings.forEachIndexed { index, scale ->
                        drawCircle(
                            color = Color(0xFF8EA2FF).copy(alpha = if (sharingOn) 0.34f - index * 0.06f else 0.16f),
                            radius = size.minDimension * scale / 2f,
                            style = Stroke(width = 2.2f),
                        )
                    }
                }
                Box(
                    Modifier.size(78.dp).clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                if (sharingOn) listOf(Color(0xFF7C6CFF), Color(0xFF4D7CFF))
                                else listOf(Color(0xFF6D63F2), Color(0xFF4C6BFF)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.WifiTethering, contentDescription = L10n.tr("اشتراک‌گذاری VPN روی هات‌اسپات"), tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (!vpnOn) Color(0xCC6A4A22) else Color(0x332A3148))
                    .clickable {
                        if (!vpnOn) actions.onTab(0)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (!vpnOn) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                        Text(L10n.tr("اول تحریم‌شکن را وصل کن"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = Color(0xFFFFC14D), modifier = Modifier.size(18.dp))
                    }
                } else if (sharing) {
                    Text(L10n.tr("اشتراک فعال است"), color = Solan.green, fontFamily = Vazir, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                } else {
                    Text(
                        L10n.tr(if (sharingOn) "اشتراک روشن است؛ پروکسی هنوز روی پورت‌ها آماده نشده." else "برای اشتراک، دکمه وای‌فای را بزن."),
                        color = Solan.muted,
                        fontFamily = Vazir,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L10n.tr("هات‌اسپات از داخل برنامه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Icon(Icons.Outlined.WifiTethering, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                L10n.tr("اندروید یک وای‌فای با نام و رمز تازه می‌سازد و همین‌جا نشان داده می‌شود؛ لازم نیست به تنظیمات گوشی بروی."),
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            if (state.localHotspotOn) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HotspotValueBox(L10n.tr("نام وای‌فای"), state.localHotspotSsid.ifBlank { "—" }, Modifier.weight(1f)) { actions.onCopy(state.localHotspotSsid) }
                    HotspotValueBox(L10n.tr("رمز"), if (hidePassword) "••••••••" else state.localHotspotPassword.ifBlank { "—" }, Modifier.weight(1f)) { actions.onCopy(state.localHotspotPassword) }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x332A3148)).clickable { hidePassword = !hidePassword }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(L10n.tr(if (hidePassword) "نمایش رمز" else "پنهان کردن رمز"), color = Solan.text, fontFamily = Vazir, fontSize = 13.sp)
                        Spacer(Modifier.width(6.dp))
                        Icon(if (hidePassword) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, null, tint = Solan.muted, modifier = Modifier.size(16.dp))
                    }
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x332A3148)).clickable(onClick = actions.onStopLocalHotspot).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(L10n.tr("خاموش کردن"), color = Solan.text, fontFamily = Vazir, fontSize = 13.sp)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.PowerSettingsNew, null, tint = Solan.muted, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(L10n.tr("وصل شدن با دوربین"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(L10n.tr("دوربین دستگاه دوم را روی این کد بگیر تا بدون نوشتن رمز به این وای‌فای وصل شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    QrCard(com.solanvpn.app.vpn.HotspotShare.wifiPayload(state.localHotspotSsid, state.localHotspotPassword))
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    L10n.tr("این هات‌اسپات فقط از راه همین تحریم‌شکن اینترنت دارد؛ روی دستگاه دوم پروکسی پایین را بنویس یا کد تلگرام را اسکن کن. اگر گوشی هم‌زمان به وای‌فای دیگری وصل بود، ممکن است آن وای‌فای قطع شود."),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF6EA8FF), Color(0xFFB08CFF))))
                        .clickable(enabled = !state.localHotspotBusy, onClick = actions.onStartLocalHotspot),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            L10n.tr(if (state.localHotspotBusy) "در حال روشن کردن هات‌اسپات" else "روشن کردن هات‌اسپات"),
                            color = Color.White,
                            fontFamily = Vazir,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Outlined.WifiTethering, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x332A3148)).clickable(onClick = actions.onOpenHotspotSettings).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(L10n.tr("هات‌اسپات معمولی گوشی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.Settings, null, tint = Solan.muted, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(10.dp))
            if (!state.localHotspotOn) {
                Text(
                    L10n.tr("رمز هات‌اسپات معمولی گوشی را اندروید به برنامه‌ها نمی‌دهد؛ آن را در همان تنظیمات می‌بینی."),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L10n.tr("پروکسی برای دستگاه دوم"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Icon(Icons.Outlined.Link, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HotspotValueBox(L10n.tr("سرور (Host)"), host, Modifier.weight(1.2f)) { if (state.hotspotIp.isNotBlank()) actions.onCopy(state.hotspotIp) }
                HotspotValueBox(L10n.tr("پورت (Port)"), port, Modifier.weight(0.8f)) { actions.onCopy(port) }
            }
            Text(
                L10n.tr("کپی هر دو با هم"),
                color = Color(0xFF8EB6FF),
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Start).clickable { if (state.hotspotIp.isNotBlank()) actions.onCopy("${state.hotspotIp}:$port") }.padding(vertical = 8.dp),
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("telegram" to "تلگرام", "android" to "اندروید", "iphone" to "آیفون", "windows" to "ویندوز", "mac" to "مک", "linux" to "لینوکس").forEach { (id, label) ->
                    val selected = guide == id
                    Text(
                        L10n.tr(label),
                        color = if (selected) Color.White else Solan.text,
                        fontFamily = Vazir,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Color(0xFF3D4F86) else Color(0x332A3148)).clickable { guide = id }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            val lanContext = androidx.compose.ui.platform.LocalContext.current
            var lanAuthOn by remember { mutableStateOf(com.solanvpn.app.vpn.LanAuth.enabled(lanContext)) }
            val lanPassword = remember { com.solanvpn.app.vpn.LanAuth.password(lanContext) }
            val lanPortClash = com.solanvpn.app.vpn.LanAuth.isInternalPort(state.hotspotPort)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = lanAuthOn,
                    onCheckedChange = { com.solanvpn.app.vpn.LanAuth.setEnabled(lanContext, it); lanAuthOn = it },
                )
                Spacer(Modifier.width(10.dp))
                Text(L10n.tr("رمز برای پروکسی (بعد از اتصال دوباره اعمال می‌شود)"), color = Solan.text, fontFamily = Vazir, fontSize = 13.sp, modifier = Modifier.weight(1f))
            }
            if (lanAuthOn && lanPortClash) {
                Text(L10n.tr("روی پورت ۱۰۸۰۸ یا ۱۰۸۰۹ رمز اعمال نمی‌شود؛ پورت دیگری مثل ۸۰۸۰ انتخاب کن."), color = Color(0xFFFFB74D), fontFamily = Vazir, fontSize = 12.sp)
            }
            if (lanAuthOn && !lanPortClash) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HotspotValueBox(L10n.tr("نام کاربری"), com.solanvpn.app.vpn.LanAuth.USER, Modifier.weight(1f)) { actions.onCopy(com.solanvpn.app.vpn.LanAuth.USER) }
                    HotspotValueBox(L10n.tr("رمز"), lanPassword, Modifier.weight(1f)) { actions.onCopy(lanPassword) }
                }
                Text(L10n.tr("اگر دستگاه دوم در تنظیمات وای‌فای پروکسی دستی دارد و جای نام کاربری و رمز ندارد، رمز را خاموش کن."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            proxySteps(guide, host, port).forEachIndexed { index, step ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(Color(0xFF3D4F86)), contentAlignment = Alignment.Center) {
                        Text("${index + 1}", color = Color.White, fontFamily = Vazir, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(step, color = Solan.text, fontFamily = Vazir, fontSize = 13.sp, modifier = Modifier.weight(1f))
                }
            }
            if (guide == "telegram" && state.hotspotIp.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L10n.tr("کد تلگرام را با دوربین دستگاه دوم اسکن کن تا پروکسی خودش اضافه شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    QrCard(com.solanvpn.app.vpn.HotspotShare.telegramPayload(state.hotspotIp, state.hotspotPort, if (lanAuthOn && !lanPortClash) lanPassword else ""), 132.dp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L10n.tr("رفتار"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Icon(Icons.Outlined.Tune, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = state.hotspotAuto, onCheckedChange = actions.onHotspotAuto)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("روشن شدن خودکار با هات‌اسپات گوشی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                    Text(L10n.tr("با روشن شدن هات‌اسپات شروع و با خاموش شدنش بسته می‌شود"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                }
                Icon(Icons.Outlined.WifiTethering, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = state.hotspotAlwaysOn, onCheckedChange = actions.onHotspotAlwaysOn)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("همیشه روشن"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                    Text(L10n.tr("برای وقتی دستگاه‌ها به یک وای‌فای مشترک وصل‌اند، نه هات‌اسپات"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                }
                Icon(Icons.Outlined.PowerSettingsNew, null, tint = Solan.muted, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(L10n.tr("پورت"), color = Solan.muted, fontFamily = Vazir, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(8080 to "پیشنهادی", 1080 to "SOCKS", 10808 to "v2rayN", 2080 to "جایگزین").forEach { (value, label) ->
                    val selected = state.hotspotPort == value
                    Column(
                        Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Color(0xFF3D4F86) else Color(0x332A3148)).clickable { actions.onHotspotPort(value.toString()) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(value.toString(), color = if (selected) Color(0xFF9EC1FF) else Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                        Text(L10n.tr(label), color = Solan.muted, fontFamily = Vazir, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF3D4F86)).clickable { actions.onHotspotPort(customPort) }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(L10n.tr("ثبت"), color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
                androidx.compose.material3.OutlinedTextField(
                    value = customPort,
                    onValueChange = { customPort = it.filter { ch -> ch.isDigit() }.take(5) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(L10n.tr("پورت دلخواه"), fontFamily = Vazir) },
                    singleLine = true,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                L10n.tr("مصرف دستگاه‌های وصل‌شده از حجم اشتراک تو کم می‌شود. بعد از کار، هات‌اسپات را خاموش کن."),
                color = Color(0xFFFFC14D),
                fontFamily = Vazir,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L10n.tr("دستگاه‌های وصل"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Icon(Icons.Outlined.Devices, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(10.dp))
            if (state.hotspotClients.isEmpty()) {
                Text(
                    L10n.tr("وقتی اشتراک روشن شد، دستگاه‌هایی که از اتصال تو رد می‌شوند همین‌جا می‌آیند."),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                state.hotspotClients.forEach { ip ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(ip, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(L10n.tr("کپی"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable { actions.onCopy(ip) }.padding(6.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HotspotValueBox(label: String, value: String, modifier: Modifier, onCopy: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x332A3148)).clickable(onClick = onCopy).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ContentCopy, contentDescription = L10n.tr("کپی"), tint = Solan.muted, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(value, color = Color(0xFF9EC1FF), fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

private fun proxySteps(guide: String, host: String, port: String): List<String> = when (guide) {
    "android" -> listOf(
        "دستگاه دوم را به همین وای‌فای یا هات‌اسپات وصل کن.",
        "در تنظیمات وای‌فای، پروکسی را دستی کن.",
        "میزبان را $host و پورت را $port بگذار. همین پورت هم HTTP است هم SOCKS5.",
    )
    "iphone" -> listOf(
        "آیفون را به همین وای‌فای یا هات‌اسپات وصل کن.",
        "Settings > Wi-Fi > دکمه i > Configure Proxy > Manual را باز کن.",
        "Server را $host و Port را $port بنویس.",
    )
    "windows" -> listOf(
        "ویندوز را به همین شبکه وصل کن.",
        "Settings > Network & internet > Proxy را باز کن و پروکسی دستی را روشن کن.",
        "Address را $host و Port را $port بگذار.",
    )
    "mac" -> listOf(
        "مک را به همین شبکه وصل کن.",
        "System Settings > Network > Wi-Fi > Details > Proxies را باز کن.",
        "Web Proxy و SOCKS Proxy را با $host و پورت $port روشن کن.",
    )
    "linux" -> listOf(
        "لینوکس را به همین شبکه وصل کن.",
        "Settings > Network > Network Proxy را روی Manual بگذار.",
        "HTTP و SOCKS را $host و پورت $port کن.",
    )
    else -> listOf(
        "تلگرام تنظیمات پروکسی وای‌فای را نمی‌خواند و باید خودش پروکسی داشته باشد.",
        "با دوربین دستگاه دوم کد تلگرام را اسکن کن؛ تلگرام باز می‌شود و پروکسی را خودش اضافه می‌کند.",
        "یا در تلگرام: Settings > Data and Storage > Proxy > Add Proxy، نوع SOCKS5، Server را $host و Port را $port بنویس.",
    )
}

@Composable
private fun HotspotCopyRow(label: String, value: String, onCopy: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Text(value, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
        }
        Text(L10n.tr("کپی"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable { onCopy(value) }.padding(8.dp))
    }
}

@Composable
private fun VpnSettingsPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("تنظیمات تحریم‌شکن"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("امنیت و اتصال"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text(L10n.tr("جلوگیری از نشت"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            Text(L10n.tr("در تنظیمات VPN اندروید، Always-on VPN و Block connections without VPN را روشن کن تا ترافیک بدون تونل بیرون نرود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            GradientButton(L10n.tr("تنظیم"), onClick = actions.onVpnSystemSettings)
            VpnToggle("اتصال خودکار بعد از روشن شدن گوشی", "اگر قبلاً وصل بودی، بعد از روشن شدن گوشی دوباره وصل می‌شود.", state.bootReconnect, actions.onBootReconnect)
            Spacer(Modifier.height(8.dp))
            Text(L10n.tr("حالت ضد فیلتر"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            Text(L10n.tr("تکه‌تکه کردن TLS hello برای عبور از فیلتر. اگر وصل باشی همان لحظه روی تونل اعمال می‌شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("off" to "خاموش", "mild" to "ملایم", "strong" to "قوی", "very" to "خیلی قوی").forEach { (id, label) ->
                    LanguagePill(L10n.tr(label), state.fragment == id, Modifier.weight(1f)) { actions.onFragment(id) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("رفتار"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            VpnToggle("اتصال دوباره بعد از قطع ناگهانی", "اگر تونل بی‌خبر قطع شد، سرویس دوباره وصل می‌شود.", state.reconnectDrop, actions.onReconnectDrop)
            VpnToggle("پیدا کردن خودکار سرور جایگزین", "اگر سرور انتخابی جواب نداد، سریع‌ترین سرور پاسخ‌گو وصل می‌شود.", state.failover, actions.onFailover)
            VpnToggle("هشدار پینگ بالا", "اگر پینگ واقعی از ۵۰۰ میلی‌ثانیه بیشتر شود، در اعلان خبر می‌دهد.", state.pingAlert, actions.onPingAlert)
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("شبکه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            VpnToggle("مسدودسازی تبلیغات", "دامنه‌های تبلیغ و ردیاب به خروجی مسدود فرستاده می‌شوند.", state.blockAds, actions.onBlockAds)
            Spacer(Modifier.height(8.dp))
            SettingsGhost(L10n.tr("سایت‌های تحریمی"), Modifier.fillMaxWidth()) { actions.onPage("routes") }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp).clickable { actions.onPage("ping") }) {
            Text(L10n.tr("پینگ روی صفحه (داخل بازی)"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                L10n.tr(if (state.overlay && state.overlayRunning && state.overlayPingMs >= 0) "روشن · ${state.overlayPingMs.toString().toFaDigits()} ms" else if (state.overlay) "روشن" else "خاموش"),
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("اعلان اتصال"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            VpnToggle("زمان اتصال در اعلان", "کرنومتر اعلان همان لحظه روشن یا خاموش می‌شود.", state.notifyChrono, actions.onNotifyChrono)
            VpnToggle("سرعت و حجم در اعلان", "سرعت دانلود و آپلود و حجم نشست هر دو ثانیه به‌روز می‌شود.", state.notifySpeed, actions.onNotifySpeed)
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("آیکون نوار بالای گوشی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(L10n.tr("آیکون وضعیت باید تک‌رنگ باشد. انتخاب هر نشان، شبح همان آیکون را روی اعلان VPN می‌گذارد."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            BrandIconPicker(state.brandIcon, actions.onBrandIcon)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingsGhost(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(48.dp).glass(14.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(L10n.tr(label), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LanguagePill(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(42.dp).clip(RoundedCornerShape(22.dp))
            .background(if (selected) Color(0xFF3A4A88) else Color(0x331A2036))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Solan.text, fontFamily = Vazir, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 13.sp)
    }
}

@Composable
private fun ThemeThumb(id: String, selected: Boolean, onClick: () -> Unit) {
    val palette = paletteFor(if (id == "clock") clockTheme(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) else id, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(78.dp).clickable(onClick = onClick)) {
        Box(
            Modifier.size(width = 72.dp, height = 72.dp).clip(RoundedCornerShape(18.dp))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(palette.bgTop, palette.accent, palette.bgBottom)))
                .then(if (selected) Modifier.clip(RoundedCornerShape(18.dp)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Text("✓", color = Color(0xFF3D6BFF), fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(L10n.tr(themeLabel(id)), color = if (selected) Solan.text else Solan.muted, fontFamily = Vazir, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun PermissionsPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("دسترسی‌ها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(8.dp))
        PermissionRow(L10n.tr("اعلان‌ها"), state.notificationsGranted, actions.onRequestNotifications)
        PermissionRow(L10n.tr("اتصال VPN"), state.vpnGranted, actions.onRequestVpn)
        PermissionRow(L10n.tr("نمایش روی برنامه‌ها"), state.overlayGranted, actions.onRequestOverlay)
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("بررسی دوباره"), onClick = actions.onCheckPermissions)
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onRequest: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).glass(14.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            Text(if (granted) L10n.tr("داده شده") else L10n.tr("داده نشده"), color = if (granted) Solan.green else Solan.danger, fontFamily = Vazir, fontSize = 12.sp)
        }
        if (!granted) Text(L10n.tr("اجازه"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable(onClick = onRequest).padding(8.dp))
    }
}

@Composable
private fun LogsPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("گزارش خطاها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            state.diagnosticLog.ifBlank { L10n.tr("گزارشی ثبت نشده است.") },
            color = Solan.muted,
            fontFamily = Vazir,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
        )
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("به پشتیبانی"), onClick = actions.onSendLogs)
    }
}

@Composable
private fun AboutPage(actions: ShellActions) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("درباره"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(8.dp))
        Text(SettingsHub.aboutTitle(com.solanvpn.app.BuildConfig.VERSION_NAME), color = Solan.text, fontFamily = Vazir)
        Text(L10n.tr("سازنده: مهران تیزهوش"), color = Solan.muted, fontFamily = Vazir)
    }
}

@Composable
private fun DnsPage(state: UiState, actions: ShellActions) {
    val ordered = com.solanvpn.app.data.DnsCatalog.sorted(state.dns, state.dnsPings)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("صولان DNS"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(8.dp))
        Text(L10n.tr("فهرست DNS از سرور همگام می‌شود و اگر اینترنت نباشد از حافظهٔ گوشی می‌آید."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        ordered.forEach { preset ->
            val ping = state.dnsPings[preset.id]
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(14.dp).clickable { actions.onDns(preset.id) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlossIcon(Icons.Outlined.Dns, if (preset.id == state.selectedDnsId) listOf(Color(0xFF149E78), Color(0xFF3DDCFF)) else listOf(Color(0xFF1AA6A6), Color(0xFF3DDCFF)), 62.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(preset.name, color = Solan.text, fontFamily = Vazir)
                    Text("${preset.primary}  ${preset.secondary}", color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                }
                if (ping != null) {
                    Text(if (ping >= 0) "$ping ms" else L10n.tr("بی‌پاسخ"), color = if (ping >= 0) Solan.green else Solan.danger, fontFamily = Vazir, fontSize = 12.sp)
                }
            }
        }
        if (state.dns.isEmpty()) {
            Text(L10n.tr("DNS فعالی در پنل ثبت نشده است"), color = Solan.muted, fontFamily = Vazir)
        }
        if (state.dnsResult.isNotBlank()) {
            Text(
                state.dnsResult,
                color = if (state.dnsResult.contains(" ms")) Solan.green else Solan.danger,
                fontFamily = Vazir,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr(if (state.dnsTesting) "در حال تست پینگ DNS" else "تست پینگ DNS"), enabled = !state.dnsTesting, onClick = actions.onPingDns)
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("انتخاب خودکار بهترین DNS"), enabled = !state.dnsTesting, onClick = actions.onBestDns)
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("اتصال به DNS انتخابی"), onClick = actions.onDnsConnect)
    }
}

@Composable
private fun PingPage(state: UiState, actions: ShellActions) {
    val live = state.overlay && state.overlayRunning
    val subtitle = when {
        live && state.overlayPingMs >= 0 -> L10n.tr("روشن") + " · " + state.overlayPingMs.toString().toFaDigits() + " ms"
        state.overlay -> L10n.tr("روشن")
        else -> L10n.tr("خاموش")
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(Color(0x332A3358)).clickable(onClick = actions.onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = L10n.tr("بازگشت"), tint = Solan.text)
            }
            Text(
                L10n.tr("پینگ روی صفحه"),
                color = Solan.text,
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.width(42.dp))
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().glass(28.dp).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlossIcon(Icons.Outlined.Speed, listOf(Color(0xFF14B88A), Color(0xFF5BE0B0)), 52.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(L10n.tr("پینگ روی صفحه (داخل بازی)"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(subtitle, color = if (live) Solan.green else Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
                }
                Switch(checked = state.overlay, onCheckedChange = actions.onOverlay)
            }
            if (!state.overlayGranted) {
                Spacer(Modifier.height(8.dp))
                Text(L10n.tr("برای حباب پینگ، اجازهٔ نمایش روی برنامه‌ها را بده. بعد از برگشتن، حباب خودش روشن می‌شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            }
            Spacer(Modifier.height(14.dp))
            Text(L10n.tr("هر چند ثانیه یک بار؟"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.solanvpn.app.vpn.OverlayPing.intervals.forEach { second ->
                    val selected = state.overlaySeconds == second
                    Text(
                        second.toString().toFaDigits() + " " + L10n.tr("ثانیه"),
                        color = if (selected) Color.White else Solan.muted,
                        fontFamily = Vazir,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (selected) Color(0xFF2A6B58) else Color(0x332A3148))
                            .clickable { actions.onOverlaySeconds(second) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(L10n.tr("وقتی صولان وی‌پی‌ان وصل است پینگ واقعی از داخل تونل گرفته می‌شود؛ وقتی قطع است به این مقصد:"), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.solanvpn.app.vpn.OverlayPing.targets.forEach { target ->
                    val selected = state.overlayHost == target.host
                    Text(
                        L10n.tr(target.label),
                        color = if (selected) Color.White else Solan.text,
                        fontFamily = Vazir,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (selected) Color(0xFF3D4F86) else Color(0x332A3148))
                            .clickable { actions.onOverlayHost(target.host) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            L10n.tr("حباب پینگ را با انگشت جابه‌جا کن؛ با یک لمس برنامه باز می‌شود. رنگ سبز یعنی پینگ عالی و نارنجی و قرمز یعنی کند یا قطع."),
            color = Solan.muted,
            fontFamily = Vazir,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun HistoryPage(state: UiState, actions: ShellActions) {
    val rows = state.history.filter { state.historyFilter == "all" || it.kind == state.historyFilter }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("تاریخچه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            listOf("all" to L10n.tr("همه"), "proxy" to L10n.tr("تحریم‌شکن"), "dns" to "DNS").forEach { (id, label) ->
                Text(label, color = if (state.historyFilter == id) Solan.accent else Solan.muted, fontFamily = Vazir, modifier = Modifier.clickable { actions.onHistoryFilter(id) })
            }
        }
        Text(L10n.tr("پاک کردن تاریخچه"), color = Solan.danger, fontFamily = Vazir, modifier = Modifier.clickable { actions.onClearHistory() })
        LazyColumn {
            items(rows, key = { it.id }) { row ->
                val cal = Calendar.getInstance().apply { timeInMillis = row.startedAt }
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).glass(14.dp).padding(10.dp)) {
                    Text("${flagEmoji(row.country)} ${row.title}", color = Solan.text, fontFamily = Vazir)
                    Text(
                        "${formatJalali(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))} · ${formatDuration(row.durationMs)} · ↓ ${formatTraffic(row.down)} ↑ ${formatTraffic(row.up)}" +
                            if (row.ping >= 0) " · ${row.ping.toString().toFaDigits()} ms" else "",
                        color = Solan.muted,
                        fontFamily = Vazir,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SupportPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L10n.tr("پشتیبانی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple(L10n.tr("واتساپ"), "whatsapp", listOf(Color(0xFF1FAF6B), Color(0xFF5BE39A))),
                Triple(L10n.tr("تلگرام"), "telegram", listOf(Color(0xFF2A8CFF), Color(0xFF6EC8FF))),
                Triple(L10n.tr("اینستاگرام"), "instagram", listOf(Color(0xFFE14B8A), Color(0xFFFFB15A))),
            ).forEach { (label, kind, colors) ->
                Column(
                    Modifier.weight(1f).glass(16.dp).clickable { actions.onSocial(kind) }.padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    GlossIcon(toolIcon(if (kind == "telegram") "tg" else kind), colors, 62.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(label, color = Solan.text, fontFamily = Vazir, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        listOf("technical" to L10n.tr("فنی و اتصال"), "payment" to L10n.tr("پرداخت و خرید"), "account" to L10n.tr("اشتراک و حساب"), "feedback" to L10n.tr("پیشنهاد و خبر"), "other" to L10n.tr("سایر")).forEach { (id, label) ->
            MiniCard(if (state.supportTopic == id) "✓ $label" else label, Modifier.fillMaxWidth().padding(vertical = 3.dp)) { actions.onSupportTopic(id) }
        }
        Spacer(Modifier.height(8.dp))
        state.faqs.take(4).forEach { faq ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(14.dp).padding(10.dp)) {
                Text(faq.question, color = Solan.text, fontFamily = Vazir)
                Text(faq.answer, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            }
        }
        androidx.compose.material3.OutlinedTextField(
            value = state.supportBody,
            onValueChange = actions.onSupportBody,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            placeholder = { Text(L10n.tr("پیام خود را بنویسید"), fontFamily = Vazir) },
        )
        if (state.openTicketId > 0L) {
            Text(L10n.tr("پاسخ به گفتگوی انتخاب‌شده"), color = Solan.accent, fontFamily = Vazir, fontSize = 12.sp)
            Text(L10n.tr("گفتگوی جدید"), color = Solan.muted, fontFamily = Vazir, modifier = Modifier.clickable { actions.onOpenTicket(0L) }.padding(vertical = 4.dp))
        }
        GradientButton(if (state.openTicketId > 0L) L10n.tr("ارسال پاسخ") else L10n.tr("ارسال پیام"), onClick = actions.onSendSupport)
        state.tickets.forEach { ticket ->
            val open = ticket.id == state.openTicketId
            Column(Modifier.fillMaxWidth().padding(top = 8.dp).glass(14.dp).clickable { actions.onOpenTicket(ticket.id) }.padding(10.dp)) {
                Text(
                    "${ticket.topic} · ${ticket.status}" + if (open) L10n.tr(" · انتخاب‌شده") else "",
                    color = Solan.accent,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                )
                val messages = if (open) ticket.messages else ticket.messages.takeLast(3)
                messages.forEach { message ->
                    Text("${if (message.sender == "admin") L10n.tr("پشتیبانی") else L10n.tr("شما")}: ${message.body}", color = Solan.text, fontFamily = Vazir, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun FilterPage(state: UiState, actions: ShellActions) {
    val query = state.appQuery.trim()
    val apps = state.apps.filter { it.system == state.showSystemApps && (query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("فیلتر برنامه‌ها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Text(L10n.tr("برنامه‌های قفل‌شده از تونل خارج می‌شوند. اگر اتصال برقرار باشد، تغییر همان لحظه روی تونل اعمال می‌شود."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(L10n.tr("نصب‌شده"), color = if (!state.showSystemApps) Solan.accent else Solan.muted, fontFamily = Vazir, modifier = Modifier.clickable { actions.onSystemApps(false) })
            Text(L10n.tr("سیستمی"), color = if (state.showSystemApps) Solan.accent else Solan.muted, fontFamily = Vazir, modifier = Modifier.clickable { actions.onSystemApps(true) })
            Text(L10n.tr("بارگذاری"), color = Solan.green, fontFamily = Vazir, modifier = Modifier.clickable { actions.onLoadApps() })
        }
        androidx.compose.material3.OutlinedTextField(value = state.appQuery, onValueChange = actions.onAppQuery, modifier = Modifier.fillMaxWidth(), placeholder = { Text(L10n.tr("جستجو"), fontFamily = Vazir) })
        LazyColumn {
            items(apps, key = { it.packageName }) { app ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(12.dp).clickable { actions.onExclude(app.packageName) }.padding(10.dp)) {
                    Text(app.label, color = Solan.text, fontFamily = Vazir, modifier = Modifier.weight(1f))
                    Text(if (app.packageName in state.excluded) L10n.tr("خارج") else L10n.tr("داخل"), color = if (app.packageName in state.excluded) Solan.accent else Solan.muted, fontFamily = Vazir)
                }
            }
        }
    }
}

@Composable
private fun NewsPage(state: UiState, actions: ShellActions) {
    val detail = state.news.firstOrNull { it.id == state.newsDetailId }
    LaunchedEffect(state.news, state.newsDetailId) {
        if (detail == null && state.news.isNotEmpty() && state.unread > 0) {
            actions.onNewsSeen()
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        if (detail != null) {
            Text(detail.title, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Spacer(Modifier.height(8.dp))
            Text(detail.jalali, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Text(detail.body, color = Solan.text, fontFamily = Vazir, fontSize = 15.sp)
        } else {
            Text(L10n.tr("اخبار و اعلانات"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            if (state.news.isEmpty()) {
                Text(L10n.tr("اعلانی از پنل دریافت نشده است"), color = Solan.muted, fontFamily = Vazir)
            }
            state.news.forEach { item ->
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).glass().clickable { actions.onOpenNews(item.id) }.padding(12.dp)
                        .then(if (item.id == state.focusNewsId) Modifier.background(Color(0x332EE6A6)) else Modifier),
                ) {
                    Text(
                        item.title + if (item.id in state.readNews) L10n.tr(" · خوانده‌شده") else L10n.tr(" · خوانده‌نشده"),
                        color = if (item.special) Solan.accent else Solan.text,
                        fontFamily = Vazir,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(item.jalali, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
                    Text(item.body, color = Solan.text, fontFamily = Vazir, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun FaqPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("سوالات متداول"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        state.faqs.forEach { faq ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).glass().padding(12.dp)) {
                Text(faq.question, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Medium)
                Text(faq.answer, color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun RoutesPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("مسیرها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).glass().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L10n.tr("فقط سایت‌های تحریمی"), color = Solan.text, fontFamily = Vazir, modifier = Modifier.weight(1f))
            Switch(checked = state.sanctionedOnly, onCheckedChange = actions.onSanctioned)
        }
        if (state.sites.isEmpty()) {
            Text(L10n.tr("سایتی در پنل ثبت نشده است. تا وقتی فهرستی نباشد، این حالت اتصال را شروع نمی‌کند."), color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        state.sites.forEach { site ->
            Text("${site.title} · ${site.domain}", color = Solan.muted, fontFamily = Vazir, modifier = Modifier.padding(vertical = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("فیلتر برنامه‌ها"), onClick = { actions.onPage("filter") })
    }
}

@Composable
private fun GeneralPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("عمومی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("زبان برنامه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguagePill("فارسی", state.language == "fa", Modifier.weight(1f)) { actions.onLanguage("fa") }
                LanguagePill("English", state.language == "en", Modifier.weight(1f)) { actions.onLanguage("en") }
                LanguagePill("العربية", state.language == "ar", Modifier.weight(1f)) { actions.onLanguage("ar") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("تم و پس‌زمینه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(L10n.tr("«زنده با ساعت» با گذر روز آرام عوض می‌شود؛ سحر، روز، غروب و شب."), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("cosmic", "sunset", "aurora", "ocean", "clock").forEach { id ->
                    ThemeThumb(id, state.theme == id) { actions.onTheme(id) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("آیکون صولان وی‌پی‌ان"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(L10n.tr("انتخاب آیکون، نشان نوار بالا، لوگوی خانه و آیکون صفحه اصلی گوشی را همان لحظه عوض می‌کند."), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            BrandIconPicker(state.brandIcon, actions.onBrandIcon)
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("ویجت و کاشی سریع"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGhost(L10n.tr("+ کاشی سریع"), Modifier.weight(1f), actions.onAddTile)
                SettingsGhost(L10n.tr("+ ویجت صفحه اصلی"), Modifier.weight(1f), actions.onPinWidget)
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("راهنمای برنامه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            GradientButton(L10n.tr("نمایش"), onClick = actions.onShowGuide)
        }
        Spacer(Modifier.height(12.dp))
        androidx.compose.material3.OutlinedTextField(value = state.apiBase, onValueChange = actions.onApiDraft, modifier = Modifier.fillMaxWidth(), placeholder = { Text(L10n.tr("آدرس سرور"), fontFamily = Vazir) })
        Spacer(Modifier.height(8.dp))
        GradientButton(L10n.tr("ذخیره آدرس سرور"), onClick = { actions.onSaveApi(state.apiBase) })
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ReportsPage(state: UiState, actions: ShellActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Back(actions)
        Text(L10n.tr("گزارش و درباره"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("گزارش خرابی"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                if (state.crashSummary.isBlank()) L10n.tr("چیزی ثبت نشده؛ برنامه روی این گوشی بسته نشده است.") else state.crashSummary,
                color = Solan.muted,
                fontFamily = Vazir,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L10n.tr("ارسال خودکار گزارش خرابی"), color = Solan.text, fontFamily = Vazir, modifier = Modifier.weight(1f))
                Switch(checked = state.crashAutoSend, onCheckedChange = actions.onCrashAuto)
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp)) {
            Text(L10n.tr("گزارش خطاها"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGhost(L10n.tr("نمایش"), Modifier.weight(1f)) { actions.onPage("logs") }
                SettingsGhost(L10n.tr("پاک کن"), Modifier.weight(1f), actions.onClearLogs)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGhost(L10n.tr("به پشتیبانی"), Modifier.weight(1f), actions.onSendLogs)
                SettingsGhost(L10n.tr("اشتراک"), Modifier.weight(1f), actions.onShareLogs)
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().glass().padding(16.dp).clickable { actions.onPage("about") }) {
            Text(L10n.tr("درباره"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(SettingsHub.aboutTitle(com.solanvpn.app.BuildConfig.VERSION_NAME), color = Solan.text, fontFamily = Vazir)
            Text(L10n.tr("سازنده: مهران تیزهوش"), color = Solan.muted, fontFamily = Vazir, fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SimplePage(title: String, body: String, actions: ShellActions) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Back(actions)
        Text(title, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Solan.muted, fontFamily = Vazir)
    }
}

@Composable
private fun Back(actions: ShellActions) {
    Text(L10n.tr("بازگشت"), color = Solan.accent, fontFamily = Vazir, modifier = Modifier.clickable { actions.onBack() }.padding(bottom = 8.dp))
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(L10n.tr(text), color = color, fontFamily = Vazir, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun MiniCard(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.glass(14.dp).clickable(onClick = onClick).padding(12.dp), contentAlignment = Alignment.Center) {
        Text(L10n.tr(label), color = Solan.text, fontFamily = Vazir, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Orb(value: String, label: String, modifier: Modifier) {
    Column(modifier.glass().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
        Text(label, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
    }
}

@Composable
private fun InfoRow(label: String, value: String, actions: ShellActions) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(14.dp).clickable { if (value.isNotBlank()) actions.onCopy(value) }.padding(12.dp)) {
        Text(L10n.tr(label), color = Solan.muted, fontFamily = Vazir, modifier = Modifier.weight(1f))
        Text(value.ifBlank { "—" }, color = Solan.text, fontFamily = Vazir)
    }
}

private fun pingProgress(state: UiState): String {
    if (state.pingTotal <= 0) return L10n.tr("در حال تست پینگ…")
    return L10n.tr("در حال تست پینگ… ${state.pingDone.toString().toFaDigits()} از ${state.pingTotal.toString().toFaDigits()}")
}

private fun statusLabel(phase: VpnPhase): String = phaseLabel(phase)

private fun toolIcon(target: String) = when (target) {
    "dns" -> Icons.Outlined.Dns
    "hotspot" -> Icons.Outlined.WifiTethering
    "telegram", "tg" -> Icons.Outlined.Send
    "ping", "test" -> Icons.Outlined.Speed
    "history" -> Icons.Outlined.History
    "servers" -> Icons.Outlined.Public
    "sub" -> Icons.Outlined.Devices
    "filter" -> Icons.Outlined.Apps
    "buy" -> Icons.Outlined.ShoppingBag
    "plan" -> Icons.Outlined.WorkspacePremium
    "support" -> Icons.Outlined.SupportAgent
    "news" -> Icons.Outlined.Notifications
    "vpnsettings" -> Icons.Outlined.Tune
    "routes" -> Icons.Outlined.AutoAwesome
    "faq" -> Icons.Outlined.HelpOutline
    "whatsapp" -> Icons.Outlined.Chat
    "instagram" -> Icons.Outlined.PhotoCamera
    "settings" -> Icons.Outlined.Settings
    else -> Icons.Outlined.CardGiftcard
}

private fun toolColors(target: String): List<Color> = when (target) {
    "dns" -> listOf(Color(0xFF12B8C8), Color(0xFF3DDCFF))
    "hotspot" -> listOf(Color(0xFFFF7A3D), Color(0xFF3DDCFF))
    "ping" -> listOf(Color(0xFF14B88A), Color(0xFF5BE0B0))
    "history" -> listOf(Color(0xFF3D6BFF), Color(0xFF8EA2FF))
    "test" -> listOf(Color(0xFFFF4F86), Color(0xFFFF8FB0))
    "servers" -> listOf(Color(0xFF7A4DFF), Color(0xFFC09BFF))
    "filter" -> listOf(Color(0xFF2FBF71), Color(0xFF8BE36A))
    "sub" -> listOf(Color(0xFF8B5CFF), Color(0xFFE0A6FF))
    "buy" -> listOf(Color(0xFFFF7A3D), Color(0xFFFFB15A))
    "plan" -> listOf(Color(0xFFFFB020), Color(0xFFFFD36A))
    "news" -> listOf(Color(0xFFFF8A3D), Color(0xFFFFC46A))
    "support" -> listOf(Color(0xFF2AA7FF), Color(0xFF6AD0FF))
    "vpnsettings" -> listOf(Color(0xFFFF8A3D), Color(0xFFFFC46A))
    "routes" -> listOf(Color(0xFF7C3AED), Color(0xFFC084FC))
    "whatsapp" -> listOf(Color(0xFF1FAF6B), Color(0xFF5BE39A))
    "tg" -> listOf(Color(0xFF1E9BFF), Color(0xFF7AD4FF))
    "instagram" -> listOf(Color(0xFFE14B8A), Color(0xFFFFB15A))
    "settings" -> listOf(Color(0xFF5B6CFF), Color(0xFF9AA6FF))
    "faq" -> listOf(Color(0xFF4C6BFF), Color(0xFF9AA6FF))
    else -> listOf(Color(0xFFB15CFF), Color(0xFFE0A6FF))
}

private fun settingsIcon(page: String) = when (page) {
    "general" -> Icons.Outlined.Tune
    "routes" -> Icons.Outlined.Shield
    "filter" -> Icons.Outlined.Apps
    "permissions" -> Icons.Outlined.Lock
    else -> Icons.Outlined.HelpOutline
}

private fun settingsColors(page: String): List<Color> = when (page) {
    "general" -> listOf(Color(0xFF3D6BFF), Color(0xFF7C5CFF))
    "routes" -> listOf(Color(0xFF149E78), Color(0xFF3DDCFF))
    "filter" -> listOf(Color(0xFF2FBF71), Color(0xFF8BE36A))
    "permissions" -> listOf(Color(0xFF2A8CFF), Color(0xFF6EC8FF))
    else -> listOf(Color(0xFFB15CFF), Color(0xFFE0A6FF))
}

fun flagEmoji(code: String): String {
    val cc = code.trim().uppercase()
    if (cc.length != 2 || cc.any { it !in 'A'..'Z' }) return "🌐"
    val first = Character.codePointAt(cc, 0) - 'A'.code + 0x1F1E6
    val second = Character.codePointAt(cc, 1) - 'A'.code + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

@Composable
private fun UpdateBanner(state: UiState, actions: ShellActions) {
    val info = state.updateInfo ?: return
    Column(Modifier.fillMaxWidth().glass(18.dp).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                L10n.tr("نسخهٔ جدید موجود است") + " · v${info.versionName}",
                color = Solan.accent,
                fontFamily = Vazir,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            Pill("v${info.versionName}", Solan.green)
        }
        if (info.changelogFa.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(info.changelogFa, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        GradientButton(L10n.tr("دانلود نسخهٔ جدید"), onClick = actions.onDownloadUpdate)
    }
}

@Composable
private fun AppUpdateCard(state: UiState, version: String, actions: ShellActions) {
    Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(L10n.tr("به‌روزرسانی برنامه"), color = Solan.text, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    L10n.tr("نسخهٔ فعلی") + ": " + version.toFaDigits(),
                    color = Solan.muted,
                    fontFamily = Vazir,
                    fontSize = 12.sp,
                )
            }
            if (state.updateInfo != null) {
                Pill("v${state.updateInfo.versionName}", Solan.green)
            }
        }
        if (state.updateStatus.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(L10n.tr(state.updateStatus), color = if (state.updateInfo != null) Solan.green else Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        if (state.updateInfo?.changelogFa?.isNotBlank() == true) {
            Spacer(Modifier.height(4.dp))
            Text(state.updateInfo.changelogFa, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsGhost(
                if (state.updateChecking) L10n.tr("در حال بررسی به‌روزرسانی...") else L10n.tr("بررسی به‌روزرسانی"),
                Modifier.weight(1f),
                actions.onCheckUpdate,
            )
            if (state.updateInfo != null) {
                SettingsGhost(L10n.tr("دانلود نسخهٔ جدید"), Modifier.weight(1f), actions.onDownloadUpdate)
            }
        }
    }
}
