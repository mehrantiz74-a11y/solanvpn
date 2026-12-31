package com.solanvpn.app

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.provider.Settings
import android.widget.Toast
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.CosmicBackground
import com.solanvpn.app.ui.GuideOverlay
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.ui.LoginScreen
import com.solanvpn.app.ui.Shell
import com.solanvpn.app.ui.ShellActions
import com.solanvpn.app.ui.Solan
import com.solanvpn.app.ui.SolanTheme
import com.solanvpn.app.ui.stepBack
import com.solanvpn.app.vpn.AnnouncementNotifier
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.widget.SolanVpnTileService
import com.solanvpn.app.widget.SolanVpnWidgetProvider
import com.solanvpn.app.widget.WidgetController
import kotlinx.coroutines.runBlocking
import java.util.Calendar

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingMode by mutableStateOf<String?>(null)
    private var deferredTunnel: Pair<String, Boolean>? = null
    private var askedNotifications = false
    private var lastVpnPermAutoPromptAt = 0L

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val mode = pendingMode
        pendingMode = null
        vm.refreshPermissions()
        if (result.resultCode == RESULT_OK && mode != null) {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                startTunnel(mode)
            } else {
                deferredTunnel = mode to false
            }
        } else if (mode != null) {
            vm.set {
                it.copy(
                    error = L10n.tr("برای اتصال باید اجازهٔ VPN را تأیید کنید. دوباره دکمهٔ اتصال را بزنید و گزینهٔ «تأیید» را انتخاب کنید."),
                )
            }
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshPermissions() }
    private val vpnOnly = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refreshPermissions() }
    private val hotspotPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startLocalHotspot()
        else vm.set { it.copy(error = L10n.tr("برای ساخت هات‌اسپات داخل برنامه باید اجازه داده شود.")) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { enableEdgeToEdge() }
        runCatching {
            runBlocking {
                val stored = PrefsStore(this@MainActivity).current()
                L10n.applyLanguage(stored.language)
                Solan.apply(stored.theme)
            }
        }
        intent.getLongExtra(AnnouncementNotifier.EXTRA_ID, 0L).takeIf { it > 0L }?.let { vm.openAnnouncement(it) }
        handleWidgetIntent(intent)
        requestAnnouncementPermission()
        setContent {
            SolanTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val direction = if (state.language == "en") LayoutDirection.Ltr else LayoutDirection.Rtl
                val hour = Calendar.getInstance().apply { timeInMillis = if (state.now > 0L) state.now else System.currentTimeMillis() }.get(Calendar.HOUR_OF_DAY)
                LaunchedEffect(state.theme, hour) { Solan.apply(state.theme, hour) }
                LaunchedEffect(state.autoConnectRequestNonce) {
                    if (state.autoConnectRequestNonce > 0L) {
                        vm.consumeAutoConnectRequest()
                        requestTunnel("proxy")
                    }
                }
                LaunchedEffect(state.phase, state.vpnMessage) {
                    if (state.phase == VpnPhase.Error && state.vpnMessage.contains("اجازهٔ VPN")) {
                        val now = System.currentTimeMillis()
                        if (now - lastVpnPermAutoPromptAt >= 5_000L) {
                            lastVpnPermAutoPromptAt = now
                            val prep = VpnService.prepare(this@MainActivity)
                            if (prep != null) {
                                pendingMode = when {
                                    state.vpnMode == "dns" -> "dns"
                                    vm.wasLastConnectAuto() -> "smart"
                                    else -> "proxy"
                                }
                                vm.set { it.copy(info = L10n.tr("اجازهٔ VPN لغو شده بود؛ لطفاً دوباره تأیید کنید")) }
                                vpnPermission.launch(prep)
                            } else {
                                vm.set {
                                    it.copy(
                                        error = L10n.tr("اجازهٔ VPN توسط سیستم مسدود شده؛ اگر فیلترشکن دیگری فعال است خاموش کنید و دوباره تلاش کنید."),
                                    )
                                }
                            }
                        }
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    BackHandler(enabled = state.stepBack() != null) { vm.goBack() }
                    Box(Modifier.fillMaxSize()) {
                        when (state.boot) {
                            Boot.Splash -> CosmicBackground {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Image(painterResource(com.solanvpn.app.ui.BrandIcons.colorRes(state.brandIcon)), null, Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
                                }
                            }
                            Boot.Login -> LoginScreen(
                                state = state,
                                onChange = vm::set,
                                onLogin = vm::submitLogin,
                                onSaveApi = vm::saveApi,
                                onOffline = vm::offlineLogin,
                                onPurchase = { openUrl(state.purchaseUrl) },
                            )
                            Boot.App -> Shell(state, actions())
                        }
                        if (state.guideOpen && state.boot != Boot.Splash) {
                            GuideOverlay(
                                step = state.guideStep,
                                onNext = vm::guideNext,
                                onBack = vm::guideBack,
                                onSkip = vm::closeGuide,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun actions() = ShellActions(
        onTab = vm::selectTab,
        onPage = { page ->
            if (page == "filter") vm.loadApps()
            vm.openPage(page)
        },
        onConnect = { requestTunnel("proxy") },
        onDisconnect = vm::disconnect,
        onDnsConnect = { requestTunnel("dns", replace = tunnelLive()) },
        onTest = vm::testServers,
        onSmart = { requestTunnel("smart", replace = tunnelLive()) },
        onCountryFastest = { code -> requestTunnel("country:$code", replace = tunnelLive()) },
        onServer = vm::chooseServer,
        onConnectServer = { id ->
            vm.selectServerNow(id)
            requestTunnel("proxy", replace = tunnelLive())
        },
        onFavorite = vm::toggleFavorite,
        onFilter = { filter -> vm.set { it.copy(serverFilter = filter) } },
        onRefresh = vm::refreshAll,
        onLinkCode = vm::makeLinkCode,
        onRevokeDevice = vm::revokeDevice,
        onUnblockDevice = vm::unblockDevice,
        onLogout = vm::logout,
        onAuto = vm::setAutoConnect,
        onSanctioned = vm::setSanctioned,
        onLoadApps = vm::loadApps,
        onExclude = vm::toggleExcluded,
        onAppQuery = { query -> vm.set { it.copy(appQuery = query) } },
        onSystemApps = { system -> vm.set { it.copy(showSystemApps = system) } },
        onDns = vm::testDns,
        onPingDns = vm::pingDns,
        onBestDns = vm::chooseBestDns,
        onOverlay = { on -> vm.setOverlay(on) },
        onOverlaySeconds = { seconds -> vm.setOverlay(vm.state.value.overlay, seconds, vm.state.value.overlayHost) },
        onOverlayHost = { host -> vm.setOverlay(vm.state.value.overlay, vm.state.value.overlaySeconds, host) },
        onHistoryFilter = { filter -> vm.set { it.copy(historyFilter = filter) } },
        onClearHistory = vm::clearHistory,
        onSupportTopic = { topic -> vm.set { it.copy(supportTopic = topic) } },
        onSupportBody = { body -> vm.set { it.copy(supportBody = body) } },
        onSendSupport = vm::sendSupport,
        onOpenTicket = { id -> vm.set { it.copy(openTicketId = id) } },
        onNewsSeen = vm::markNewsSeen,
        onPurchase = { openUrl(vm.state.value.purchaseUrl) },
        onSupportLink = { openUrl(vm.state.value.supportUrl) },
        onSocial = { kind -> openSupport(kind) },
        onCopy = { text ->
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("solan", text))
            val message = L10n.tr(if (text == vm.state.value.account?.subscriptionKey) L10n.tr("کلید اشتراک کپی شد") else L10n.tr("کپی شد"))
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            vm.set { it.copy(info = message) }
        },
        onSaveApi = vm::saveApi,
        onApiDraft = { value -> vm.set { it.copy(apiBase = value) } },
        onOpenNews = vm::openAnnouncement,
        onBack = { vm.goBack() },
        onExpandCountry = vm::expandCountry,
        onReferralDraft = { value -> vm.set { it.copy(referralDraft = value) } },
        onApplyReferral = vm::applyReferralCode,
        onReseller = {
            val url = vm.state.value.resellerUrl
            if (url.isNotBlank()) openUrl(url) else vm.requestReseller()
        },
        onCrashAuto = vm::setCrashAutoSend,
        onCheckPermissions = {
            vm.refreshPermissions()
            val snap = vm.state.value
            val text = L10n.tr("اعلان: ${if (snap.notificationsGranted) "داده شده" else "داده نشده"} · VPN: ${if (snap.vpnGranted) "داده شده" else "داده نشده"} · نمایش روی برنامه: ${if (snap.overlayGranted) "داده شده" else "داده نشده"}")
            vm.set { it.copy(info = text) }
        },
        onRequestNotifications = {
            if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.refreshPermissions()
        },
        onRequestVpn = {
            val prep = VpnService.prepare(this)
            if (prep != null) vpnOnly.launch(prep) else vm.refreshPermissions()
        },
        onRequestOverlay = {
            if (Build.VERSION.SDK_INT >= 23) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                vm.refreshPermissions()
            }
        },
        onClearLogs = vm::clearDiagnostics,
        onSendLogs = vm::sendDiagnostics,
        onShareLogs = {
            val logs = vm.state.value.diagnosticLog
            if (logs.isBlank()) {
                vm.set { it.copy(error = L10n.tr("گزارشی برای اشتراک نیست")) }
            } else {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, logs), L10n.tr("اشتراک گزارش")))
            }
        },
        onLanguage = vm::setLanguage,
        onTheme = vm::setTheme,
        onShowGuide = vm::openGuide,
        onPinWidget = { pinWidget() },
        onAddTile = { addQuickTile() },
        onBootReconnect = vm::setBootReconnect,
        onFragment = vm::setFragment,
        onReconnectDrop = vm::setReconnectDrop,
        onFailover = vm::setFailover,
        onPingAlert = vm::setPingAlert,
        onBlockAds = vm::setBlockAds,
        onNotifyChrono = vm::setNotifyChrono,
        onNotifySpeed = vm::setNotifySpeed,
        onBrandIcon = vm::setBrandIcon,
        onVpnSystemSettings = {
            try {
                startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
            } catch (_: Throwable) {
                vm.set { it.copy(error = L10n.tr("تنظیمات VPN این گوشی باز نشد")) }
            }
        },
        onHotspotProxy = vm::setHotspotProxy,
        onRefreshHotspot = vm::refreshHotspot,
        onOpenHotspotSettings = { openHotspotSettings() },
        onStartLocalHotspot = { requestLocalHotspot() },
        onStopLocalHotspot = vm::stopLocalHotspot,
        onHotspotAuto = vm::setHotspotAuto,
        onHotspotAlwaysOn = vm::setHotspotAlwaysOn,
        onHotspotPort = vm::setHotspotPort,
        onCheckUpdate = { vm.checkForUpdates(silent = false) },
        onDownloadUpdate = vm::downloadAndInstallUpdate,
        onDismissBanner = vm::dismissMessages,
    )

    override fun onResume() {
        super.onResume()
        vm.onResume()
        vm.syncFromWidget()
        requestAnnouncementPermission()
        val deferred = deferredTunnel
        if (deferred != null) {
            deferredTunnel = null
            requestTunnel(deferred.first, deferred.second)
        }
    }

    private fun requestAnnouncementPermission() {
        if (askedNotifications) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedNotifications = true
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getLongExtra(AnnouncementNotifier.EXTRA_ID, 0L).takeIf { it > 0L }?.let { vm.openAnnouncement(it) }
        handleWidgetIntent(intent)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        when (intent?.getStringExtra(WidgetController.EXTRA_WIDGET)) {
            "connect" -> requestTunnel("proxy", replace = tunnelLive())
            "auto" -> requestTunnel("smart", replace = tunnelLive())
        }
        intent?.removeExtra(WidgetController.EXTRA_WIDGET)
    }

    private fun requestLocalHotspot() {
        val permission = com.solanvpn.app.vpn.HotspotPermission.runtimePermission(Build.VERSION.SDK_INT)
        if (permission == null) {
            vm.startLocalHotspot()
            return
        }
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            vm.startLocalHotspot()
        } else {
            hotspotPermission.launch(permission)
        }
    }

    private fun openHotspotSettings() {
        val intents = listOf(
            Intent("android.settings.TETHER_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_WIFI_SETTINGS),
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
        vm.set { it.copy(error = L10n.tr("تنظیمات هات‌اسپات این گوشی باز نشد")) }
    }

    private fun pinWidget() {
        if (Build.VERSION.SDK_INT < 26) {
            vm.set { it.copy(info = L10n.tr("این لانچر سنجاق کردن ویجت را پشتیبانی نمی‌کند. ویجت صولان وی‌پی‌ان را از فهرست ویجت‌های صفحه اصلی اضافه کنید.")) }
            return
        }
        val manager = AppWidgetManager.getInstance(this)
        val component = ComponentName(this, SolanVpnWidgetProvider::class.java)
        if (!manager.isRequestPinAppWidgetSupported) {
            vm.set { it.copy(info = L10n.tr("این لانچر سنجاق کردن ویجت را پشتیبانی نمی‌کند. ویجت صولان وی‌پی‌ان را از فهرست ویجت‌های صفحه اصلی اضافه کنید.")) }
            return
        }
        manager.requestPinAppWidget(component, null, null)
    }

    private fun addQuickTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val status = getSystemService(StatusBarManager::class.java)
            if (status != null) {
                status.requestAddTileService(
                    ComponentName(this, SolanVpnTileService::class.java),
                    getString(R.string.tile_label),
                    Icon.createWithResource(this, R.drawable.ic_stat_shield),
                    mainExecutor,
                ) { }
                vm.set { it.copy(info = L10n.tr("درخواست افزودن کاشی سریع فرستاده شد")) }
                return
            }
        }
        vm.set { it.copy(info = L10n.tr("برای افزودن کاشی، نوار تنظیمات سریع را باز کنید، ویرایش را بزنید و کاشی صولان وی‌پی‌ان را اضافه کنید.")) }
    }

    private fun tunnelLive(): Boolean {
        val phase = vm.state.value.phase
        return phase == VpnPhase.Connected || phase == VpnPhase.Connecting
    }

    private fun requestTunnel(mode: String, replace: Boolean = false) {
        val phase = vm.state.value.phase
        if (phase == VpnPhase.Disconnecting) return
        if ((phase == VpnPhase.Connecting || phase == VpnPhase.Connected) && !replace) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            deferredTunnel = mode to replace
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            pendingMode = if (replace) "replace:$mode" else mode
            vpnPermission.launch(prep)
        } else {
            startTunnel(mode, replace)
        }
    }

    private fun startTunnel(mode: String, replace: Boolean = false) {
        val live = replace || mode.startsWith("replace:")
        val clean = mode.removePrefix("replace:")
        val active = tunnelLive()
        when {
            clean == "dns" -> vm.connectDns(replace = live && active)
            clean == "smart" -> vm.connectLowest(replace = live && active)
            clean.startsWith("country:") -> vm.connectCountryFastest(clean.removePrefix("country:"))
            else -> vm.connectSelected("proxy", replace = live && active)
        }
    }

    private fun openSupport(kind: String) {
        val url = when (kind) {
            "whatsapp" -> vm.state.value.whatsappUrl
            "telegram" -> vm.state.value.telegramUrl
            else -> vm.state.value.instagramUrl
        }
        if (url.isBlank()) {
            vm.set { it.copy(error = "لینک این بخش هنوز در پنل مدیریت تنظیم نشده است") }
            return
        }
        openUrl(url)
    }

    private fun openUrl(url: String) {
        if (url.isBlank()) {
            vm.set { it.copy(error = "لینک خرید هنوز در پنل تنظیم نشده است") }
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
            vm.set { it.copy(error = "باز کردن لینک ممکن نشد") }
        }
    }
}
