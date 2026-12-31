package com.solanvpn.app

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solanvpn.app.data.ApiException
import com.solanvpn.app.data.Bootstrap
import com.solanvpn.app.data.CacheStore
import com.solanvpn.app.data.AppUpdater
import com.solanvpn.app.data.DiagnosticStore
import com.solanvpn.app.data.ErrorReportPolicy
import com.solanvpn.app.data.LogSanitizer
import com.solanvpn.app.data.CachedSession
import com.solanvpn.app.data.HistoryEntry
import com.solanvpn.app.data.HistoryStore
import com.solanvpn.app.data.Prefs
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.data.SolanApi
import com.solanvpn.app.ui.AppInfo
import com.solanvpn.app.ui.Boot
import com.solanvpn.app.ui.GUIDE_STEP_COUNT
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.ui.Solan
import com.solanvpn.app.ui.UiState
import com.solanvpn.app.widget.WidgetController
import com.solanvpn.app.ui.openDestination
import com.solanvpn.app.ui.openNewsDetail
import com.solanvpn.app.ui.selectDestinationTab
import com.solanvpn.app.ui.stepBack
import com.solanvpn.app.util.bestRespondingServer
import com.solanvpn.app.vpn.AnnounceSession
import com.solanvpn.app.vpn.AnnouncementInbox
import com.solanvpn.app.vpn.AnnouncementListener
import com.solanvpn.app.vpn.AnnouncementWorker
import com.solanvpn.app.vpn.DeliveredAnnouncements
import com.solanvpn.app.vpn.PushRegistration
import com.solanvpn.app.vpn.DnsQuery
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.PingOverlayService
import com.solanvpn.app.vpn.PingTarget
import com.solanvpn.app.vpn.PingTester
import com.solanvpn.app.vpn.VpnBridge
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.XrayConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = PrefsStore(app)
    private val cache = CacheStore(app)
    private val history = HistoryStore(app)
    private val api = SolanApi()
    private val vpn = VpnBridge(app)
    private val diagnostics = DiagnosticStore(app)
    private val errorReportPolicy = ErrorReportPolicy()
    private val reportFlushMutex = Mutex()
    private var updateCheckedOnce = false
    private var lastConnectionError = ""
    private val pinger = PingTester()
    private val localHotspot = com.solanvpn.app.vpn.LocalHotspot(app)
    private var overlayAwaitingPermission = false
    private val handler = CoroutineExceptionHandler { _, error ->
        _state.update { it.copy(busy = false, error = error.message ?: "خطای غیرمنتظره") }
    }
    private val _state = MutableStateFlow(UiState(history = history.read(), pings = com.solanvpn.app.data.ProcessPingStore.snapshotServers(), dnsPings = com.solanvpn.app.data.ProcessPingStore.snapshotDns(), now = System.currentTimeMillis()))
    val state: StateFlow<UiState> = _state
    private var heartbeat: Job? = null
    private var announcements: Job? = null
    private var reportedSession = 0L
    private var sessionStarted = 0L
    private var sessionKind = "proxy"
    private var sessionTitle = ""
    private var sessionCountry = ""
    private var lastPhase = VpnPhase.Disconnected
    private var reloading = false
    private var connectWatchStarted = 0L
    private var lastConnectingMsg = ""
    private var lastConnectingTitle = ""
    private var lastConnectWasAuto = false
    fun wasLastConnectAuto(): Boolean = lastConnectWasAuto

    init {
        vpn.bind()
        viewModelScope.launch(handler) {
            _state
                .map { it.info to it.error }
                .distinctUntilChanged()
                .collectLatest { (info, error) ->
                    if (info == null && error == null) return@collectLatest
                    delay(3_000L)
                    _state.update { current ->
                        if (current.info == info && current.error == error) {
                            current.copy(info = null, error = null)
                        } else {
                            current
                        }
                    }
                }
        }
        viewModelScope.launch(handler) {
            while (true) {
                delay(2500)
                if (_state.value.hotspotAuto || _state.value.page == "hotspot") refreshHotspotNow()
            }
        }
        viewModelScope.launch(handler) {
            com.solanvpn.app.vpn.OverlayState.flow.collect { live ->
                _state.update {
                    it.copy(
                        overlayRunning = live.running,
                        overlayPingMs = live.lastPingMs,
                        overlayQuality = live.quality,
                    )
                }
            }
        }
        viewModelScope.launch(handler) {
            vpn.status.collect { status ->
                val previous = lastPhase
                lastPhase = status.phase
                _state.update {
                    it.copy(
                        phase = status.phase,
                        vpnMessage = status.message,
                        vpnTitle = status.title,
                        vpnMode = status.mode,
                        up = status.up,
                        down = status.down,
                        since = status.since,
                    )
                }
                if (reloading && (status.phase == VpnPhase.Connected || status.phase == VpnPhase.Error || status.phase == VpnPhase.Disconnected)) {
                    reloading = false
                }
                if (status.phase == VpnPhase.Error && status.message.isNotBlank() && status.message != lastConnectionError) {
                    lastConnectionError = status.message
                    recordConnectionFailure(status.message)
                }
                if (status.phase == VpnPhase.Connecting) {
                    val progressed = status.message != lastConnectingMsg || status.title != lastConnectingTitle
                    if (connectWatchStarted == 0L || progressed) {
                        connectWatchStarted = System.currentTimeMillis()
                        lastConnectingMsg = status.message
                        lastConnectingTitle = status.title
                    }
                } else {
                    connectWatchStarted = 0L
                    lastConnectingMsg = ""
                    lastConnectingTitle = ""
                }
                if (status.phase == VpnPhase.Connected) {
                    lastConnectionError = ""
                    val resolvedId = status.serverId
                    val wasAuto = lastConnectWasAuto
                    if (wasAuto) lastConnectWasAuto = false
                    _state.update { state ->
                        state.copy(
                            lastConnected = true,
                            selectedServerId = if (resolvedId > 0L) resolvedId else state.selectedServerId,
                            info = if (wasAuto && status.title.isNotBlank()) "بهترین سرور انتخاب شد: ${status.title}" else state.info,
                        )
                    }
                    viewModelScope.launch(handler) {
                        prefs.update {
                            it[PrefsStore.Keys.lastConnected] = true
                            if (resolvedId > 0L) it[PrefsStore.Keys.selectedServer] = resolvedId
                        }
                        persistRuntime()
                    }
                }
                if (!reloading && previous == VpnPhase.Connected && status.phase != VpnPhase.Connected && sessionStarted > 0L) {
                    val duration = System.currentTimeMillis() - sessionStarted
                    history.add(
                        HistoryEntry(
                            id = System.currentTimeMillis(),
                            kind = sessionKind,
                            title = sessionTitle.ifBlank { status.title },
                            country = sessionCountry,
                            startedAt = sessionStarted,
                            durationMs = duration,
                            ping = _state.value.pings[_state.value.selectedServerId] ?: -1,
                            up = status.up,
                            down = status.down,
                        ),
                    )
                    sessionStarted = 0L
                    _state.update { it.copy(history = history.read()) }
                }
            }
        }
        viewModelScope.launch(handler) {
            while (isActive) {
                _state.update {
                    val elapsed = if (it.accountFetchedAt == 0L) 0L else (System.currentTimeMillis() - it.accountFetchedAt) / 1000L
                    val left = ((it.account?.remainingSeconds ?: 0L) - elapsed).coerceAtLeast(0L)
                    it.copy(now = System.currentTimeMillis(), countdownSeconds = left)
                }
                delay(1000L)
            }
        }
        viewModelScope.launch(handler) { boot() }
        viewModelScope.launch(handler) {
            while (isActive) {
                vpn.refreshFromDisk()
                refreshUsageFromLedger()
                val phase = _state.value.phase
                if (phase == VpnPhase.Connecting && connectWatchStarted > 0L &&
                    System.currentTimeMillis() - connectWatchStarted >= com.solanvpn.app.vpn.VpnConnectPolicy.TIMEOUT_MS
                ) {
                    vpn.disconnect()
                    _state.update {
                        it.copy(
                            phase = VpnPhase.Error,
                            vpnMessage = com.solanvpn.app.vpn.VpnConnectPolicy.TIMEOUT_MESSAGE,
                            error = com.solanvpn.app.vpn.VpnConnectPolicy.TIMEOUT_MESSAGE,
                        )
                    }
                    connectWatchStarted = 0L
                }
                delay(1000L)
            }
        }
    }

    fun onResume() {
        vpn.bind()
        vpn.queryService()
        vpn.refreshFromDisk()
        refreshUsageFromLedger()
        AnnouncementWorker.schedule(getApplication())
        val app = getApplication<Application>()
        if (_state.value.overlay || overlayAwaitingPermission) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(app)) {
                val shouldStart = overlayAwaitingPermission || !_state.value.overlayRunning
                overlayAwaitingPermission = false
                if (shouldStart) setOverlay(true)
            } else {
                overlayAwaitingPermission = false
                if (_state.value.overlay) {
                    setOverlay(false)
                    _state.update { it.copy(error = "اجازهٔ نمایش روی برنامه‌ها داده نشد") }
                }
            }
        }
        refreshPermissions()
        refreshDiagnostics()
        refreshHotspot()
        viewModelScope.launch(handler) {
            flushPendingReports()
            syncAnnouncements(notify = true)
            refreshSupportLinks()
            val stored = prefs.current()
            _state.update { it.copy(selectedServerId = stored.selectedServer, language = stored.language, theme = stored.theme) }
            L10n.applyLanguage(stored.language)
            Solan.apply(stored.theme)
            if (_state.value.boot == Boot.App && stored.apiBase.isNotBlank() && stored.token.isNotBlank()) {
                refresh(stored.apiBase, stored.token, stored.seenNews)
            }
        }
    }

    fun openAnnouncement(id: Long) {
        if (id <= 0L) return
        if (_state.value.boot != Boot.App) {
            _state.update { it.copy(pendingAnnouncementId = id) }
            return
        }
        _state.update { it.openNewsDetail(id) }
        markNewsRead(id)
    }

    fun set(block: (UiState) -> UiState) = _state.update(block)

    fun clearError() = _state.update { it.copy(error = null, info = null) }

    fun openPage(page: String) = _state.update { it.openDestination(page) }

    fun selectTab(tab: Int) = _state.update { it.selectDestinationTab(tab) }

    fun goBack(): Boolean {
        val closingGuide = _state.value.guideOpen && _state.value.guideStep == 0
        val next = _state.value.stepBack() ?: return false
        _state.value = next
        if (closingGuide) {
            viewModelScope.launch(handler) { prefs.update { it[PrefsStore.Keys.guideSeen] = true } }
        }
        return true
    }

    fun expandCountry(code: String) {
        _state.update { it.copy(expandedCountry = if (it.expandedCountry == code) "" else code) }
    }

    private suspend fun boot() {
        delay(700)
        val stored = prefs.current()
        L10n.applyLanguage(stored.language)
        Solan.apply(stored.theme)
        if (!updateCheckedOnce) {
            updateCheckedOnce = true
            viewModelScope.launch(handler) { checkForUpdates(silent = true) }
        }
        val cached = cache.load()
        _state.update {
            it.copy(
                apiBase = stored.apiBase,
                language = stored.language,
                theme = stored.theme,
                guideSeen = stored.guideSeen,
                guideOpen = !stored.guideSeen,
                guideStep = 0,
                deviceId = stored.deviceId,
                favorites = stored.favorites,
                excluded = stored.excluded,
                autoConnect = stored.autoConnect,
                overlay = stored.overlay,
                overlaySeconds = stored.overlaySeconds,
                overlayHost = stored.overlayHost,
                selectedServerId = stored.selectedServer,
                smart = stored.smart,
                sanctionedOnly = stored.sanctionedOnly,
                crashAutoSend = stored.crashAutoSend,
                bootReconnect = stored.bootReconnect,
                lastConnected = stored.lastConnected,
                fragment = stored.fragment,
                reconnectDrop = stored.reconnectDrop,
                failover = stored.failover,
                pingAlert = stored.pingAlert,
                blockAds = stored.blockAds,
                notifyChrono = stored.notifyChrono,
                notifySpeed = stored.notifySpeed,
                brandIcon = stored.brandIcon,
                hotspotProxyEnabled = stored.hotspotProxyEnabled,
                hotspotAuto = stored.hotspotAuto,
                hotspotAlwaysOn = stored.hotspotAlwaysOn,
                hotspotPort = stored.hotspotPort,
                dns = com.solanvpn.app.data.DnsCatalog.usable(emptyList(), com.solanvpn.app.data.DnsCatalog.decode(stored.dnsCache)),
                selectedDnsId = stored.selectedDnsId,
                readNews = stored.readNews,
                whatsappUrl = stored.whatsappUrl,
                telegramUrl = stored.telegramUrl,
                instagramUrl = stored.instagramUrl,
                offlineAvailable = cached != null && cached.servers.isNotEmpty(),
                history = history.read(),
            )
        }
        persistRuntime()
        com.solanvpn.app.LauncherIcons.apply(getApplication(), stored.brandIcon)
        refreshHotspotNow()
        refreshDiagnostics()
        refreshPermissions()
        if (stored.overlay && (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(getApplication()))) {
            setOverlay(true, stored.overlaySeconds, stored.overlayHost)
        }
        flushPendingReports()
        if (stored.apiBase.isNotBlank()) {
            val boot = withContext(Dispatchers.IO) { runCatching { api.bootstrap(stored.apiBase) }.getOrNull() }
            applyBootstrap(boot, stored)
        }
        if (stored.token.isNotBlank() && stored.apiBase.isNotBlank()) {
            AnnounceSession.save(getApplication(), stored.apiBase, stored.token)
            AnnouncementListener.start(getApplication())
            PushRegistration.start(getApplication())
            val ok = refresh(stored.apiBase, stored.token, stored.seenNews)
            if (ok) {
                enterApp()
                return
            }
        }
        if (cached != null && cached.token.isNotBlank()) {
            applyCache(cached)
            _state.update { it.copy(boot = Boot.Login, offlineAvailable = true) }
            return
        }
        _state.update { it.copy(boot = Boot.Login) }
    }

    fun saveApi(base: String) {
        viewModelScope.launch(handler) {
            val clean = com.solanvpn.app.data.canonicalApiBase(base)
            prefs.update { it[PrefsStore.Keys.apiBase] = clean }
            _state.update { it.copy(apiBase = clean, apiOpen = false) }
            val boot = withContext(Dispatchers.IO) { api.bootstrap(clean) }
            applyBootstrap(boot, prefs.current())
            val stored = prefs.current()
            if (stored.token.isNotBlank()) {
                val previousConfig = _state.value.servers.firstOrNull { it.id == _state.value.selectedServerId }?.configUri
                val previousDns = selectedDnsServers(_state.value)
                refresh(clean, stored.token, stored.seenNews)
                val next = _state.value
                val nextConfig = next.servers.firstOrNull { it.id == next.selectedServerId }?.configUri
                val nextDns = selectedDnsServers(next)
                if (tunnelLive() && (nextConfig != previousConfig || nextDns != previousDns)) {
                    reloadActiveTunnel()
                }
            }
            _state.update { it.copy(info = "آدرس سرور ذخیره شد") }
        }
    }

    fun submitLogin() {
        val snap = _state.value
        if (snap.apiBase.isBlank()) {
            _state.update { it.copy(error = "ابتدا آدرس سرور را وارد کنید", apiOpen = true) }
            return
        }
        viewModelScope.launch(handler) {
            _state.update { it.copy(busy = true, error = null) }
            val stored = prefs.current()
            val model = deviceModel()
            val osVersion = Build.VERSION.RELEASE.orEmpty()
            val version = appVersion()
            val result = withContext(Dispatchers.IO) {
                when (snap.loginTab) {
                    0 -> api.login(snap.apiBase, snap.username.trim(), snap.password, stored.deviceId, model, snap.referral.trim(), osVersion, version)
                    1 -> api.loginKey(snap.apiBase, snap.key.trim(), stored.deviceId, model, snap.referral.trim(), osVersion, version)
                    2 -> api.loginLink(snap.apiBase, snap.linkCodeInput.trim(), stored.deviceId, model, osVersion, version)
                    else -> {
                        if (!snap.guestEnabled) throw ApiException(403, "ورود رایگان در پنل مدیریت غیرفعال است")
                        api.loginGuest(snap.apiBase, stored.deviceId, model, snap.referral.trim(), osVersion, version)
                    }
                }
            }
            prefs.update {
                it[PrefsStore.Keys.token] = result.token
                it[PrefsStore.Keys.deviceId] = stored.deviceId
            }
            AnnounceSession.save(getApplication(), snap.apiBase, result.token)
            AnnouncementListener.start(getApplication())
            PushRegistration.start(getApplication())
            com.solanvpn.app.vpn.UsageLedger.clear(getApplication())
            com.solanvpn.app.vpn.UsageLedger.bindAccount(getApplication(), result.account.username, result.account.trafficResetEpoch)
            val servers = withContext(Dispatchers.IO) { serversOrEmpty(snap.apiBase, result.token) }
            cache.save(CachedSession(result.token, snap.apiBase, result.account, servers))
            _state.update {
                it.copy(
                    busy = false,
                    account = result.account,
                    servers = servers,
                    accountFetchedAt = System.currentTimeMillis(),
                    offlineAvailable = true,
                )
            }
            refresh(snap.apiBase, result.token, prefs.current().seenNews)
            enterApp()
        }
    }

    fun offlineLogin() {
        val cached = cache.load() ?: run {
            _state.update { it.copy(error = "نسخهٔ آفلاین ذخیره نشده است") }
            return
        }
        applyCache(cached)
        enterApp()
    }

    fun logout() {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            vpn.disconnect()
            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                withContext(Dispatchers.IO) {
                    runCatching { com.solanvpn.app.vpn.UsageFlush.flush(getApplication()) }
                }
            }
            if (snap.apiBase.isNotBlank() && token.isNotBlank()) {
                withContext(Dispatchers.IO) { runCatching { api.logout(snap.apiBase, token) } }
            }
            prefs.update { it[PrefsStore.Keys.token] = "" }
            AnnounceSession.clear(getApplication())
            com.solanvpn.app.data.ProcessPingStore.clear()
            cache.clear()
            com.solanvpn.app.vpn.UsageFlush.clearSession(getApplication())
            heartbeat?.cancel()
            _state.update {
                UiState(
                    boot = Boot.Login,
                    apiBase = it.apiBase,
                    guestEnabled = it.guestEnabled,
                    purchaseUrl = it.purchaseUrl,
                    supportUrl = it.supportUrl,
                    whatsappUrl = it.whatsappUrl,
                    telegramUrl = it.telegramUrl,
                    instagramUrl = it.instagramUrl,
                    resellerUrl = it.resellerUrl,
                    history = history.read(),
                    now = System.currentTimeMillis(),
                )
            }
        }
    }

    fun dismissMessages() {
        _state.update { it.copy(info = null, error = null) }
    }

    fun refreshAll() {
        viewModelScope.launch(handler) {
            val stored = prefs.current()
            if (stored.apiBase.isBlank() || stored.token.isBlank()) {
                _state.update { it.copy(error = "برای تازه‌سازی سرورها باید وارد حساب شوید") }
                return@launch
            }
            _state.update { it.copy(busy = true) }
            val ok = refresh(stored.apiBase, stored.token, stored.seenNews)
            _state.update { it.copy(busy = false, info = if (ok) "فهرست سرورها به‌روز شد" else it.info) }
        }
    }

    private suspend fun refreshSupportLinks() {
        val stored = prefs.current()
        if (stored.apiBase.isBlank()) return
        val boot = withContext(Dispatchers.IO) { runCatching { api.bootstrap(stored.apiBase) }.getOrNull() }
        applyBootstrap(boot, stored)
    }

    private suspend fun applyBootstrap(boot: Bootstrap?, stored: Prefs) {
        if (boot == null) {
            _state.update {
                it.copy(
                    whatsappUrl = stored.whatsappUrl.ifBlank { it.whatsappUrl },
                    telegramUrl = stored.telegramUrl.ifBlank { it.telegramUrl },
                    instagramUrl = stored.instagramUrl.ifBlank { it.instagramUrl },
                )
            }
            return
        }
        prefs.update {
            it[PrefsStore.Keys.whatsapp] = boot.whatsappUrl
            it[PrefsStore.Keys.telegram] = boot.telegramUrl
            it[PrefsStore.Keys.instagram] = boot.instagramUrl
        }
        _state.update {
            it.copy(
                guestEnabled = boot.guestEnabled,
                purchaseUrl = boot.purchaseUrl,
                supportUrl = boot.supportUrl,
                whatsappUrl = boot.whatsappUrl,
                telegramUrl = boot.telegramUrl,
                instagramUrl = boot.instagramUrl,
                resellerUrl = boot.resellerUrl,
            )
        }
        if (boot.dns.isNotEmpty()) applyDns(boot.dns)
    }

    private suspend fun applyDns(remote: List<com.solanvpn.app.data.DnsPreset>) {
        val cached = com.solanvpn.app.data.DnsCatalog.decode(prefs.current().dnsCache)
        val dns = com.solanvpn.app.data.DnsCatalog.usable(remote, cached)
        if (remote.isNotEmpty()) {
            prefs.update {
                it[PrefsStore.Keys.dnsCache] = com.solanvpn.app.data.DnsCatalog.encode(remote)
            }
        }
        _state.update { state ->
            val selected = when {
                dns.any { it.id == state.selectedDnsId } -> state.selectedDnsId
                else -> dns.firstOrNull()?.id ?: 0L
            }
            state.copy(dns = dns, selectedDnsId = selected)
        }
    }

    private suspend fun refresh(base: String, token: String, seen: Long): Boolean {
        return try {
            val account = withContext(Dispatchers.IO) { api.account(base, token) }
            com.solanvpn.app.vpn.UsageLedger.bindAccount(getApplication(), account.username, account.trafficResetEpoch)
            val servers = withContext(Dispatchers.IO) { serversOrEmpty(base, token) }
            val devices = withContext(Dispatchers.IO) { runCatching { api.devices(base, token) }.getOrDefault(emptyList()) }
            val news = withContext(Dispatchers.IO) { runCatching { api.news(base, token, seen) }.getOrDefault(0 to emptyList()) }
            val faqs = withContext(Dispatchers.IO) { runCatching { api.faq(base, token) }.getOrDefault(emptyList()) }
            val dns = withContext(Dispatchers.IO) { runCatching { api.dns(base, token) }.getOrDefault(emptyList()) }
            if (dns.isNotEmpty()) {
                prefs.update { it[PrefsStore.Keys.dnsCache] = com.solanvpn.app.data.DnsCatalog.encode(dns) }
            }
            val shownDns = com.solanvpn.app.data.DnsCatalog.usable(dns, com.solanvpn.app.data.DnsCatalog.decode(prefs.current().dnsCache))
            val sites = withContext(Dispatchers.IO) { runCatching { api.sites(base, token) }.getOrDefault(emptyList()) }
            val tickets = withContext(Dispatchers.IO) { runCatching { api.tickets(base, token) }.getOrDefault(emptyList()) }
            cache.save(CachedSession(token, base, account, servers))
            prefs.update { it[PrefsStore.Keys.routeDomains] = sites.map { site -> site.domain }.filter { it.isNotBlank() }.joinToString(",") }
            val readNews = prefs.current().readNews
            _state.update {
                it.copy(
                    account = account,
                    servers = servers,
                    devices = devices,
                    news = news.second,
                    unread = news.second.count { item -> item.id !in readNews },
                    readNews = readNews,
                    faqs = faqs,
                    dns = shownDns,
                    sites = sites,
                    tickets = tickets,
                    accountFetchedAt = System.currentTimeMillis(),
                    selectedDnsId = if (shownDns.any { preset -> preset.id == it.selectedDnsId }) it.selectedDnsId else shownDns.firstOrNull()?.id ?: 0L,
                    selectedServerId = if (it.selectedServerId == 0L) servers.firstOrNull()?.id ?: 0L else it.selectedServerId,
                    offlineAvailable = true,
                    offlineMode = false,
                    error = null,
                )
            }
            true
        } catch (error: Throwable) {
            if (error is ApiException && error.status == 401) {
                _state.update { it.copy(error = "نشست منقضی شده است") }
                false
            } else {
                _state.update { it.copy(error = error.message ?: "به‌روزرسانی ناموفق بود") }
                false
            }
        }
    }

    private fun applyCache(cached: CachedSession) {
        _state.update {
            it.copy(
                account = cached.account,
                servers = cached.servers,
                apiBase = cached.apiBase.ifBlank { it.apiBase },
                accountFetchedAt = System.currentTimeMillis(),
                selectedServerId = cached.servers.firstOrNull()?.id ?: 0L,
                offlineMode = true,
                info = "حالت آفلاین: کانفیگ‌های ذخیره‌شده",
            )
        }
    }

    private fun enterApp() {
        _state.update { it.copy(boot = Boot.App, busy = false) }
        viewModelScope.launch(handler) {
            val stored = prefs.current()
            com.solanvpn.app.vpn.UsageAuth.write(getApplication(), stored.apiBase, stored.token, stored.deviceId)
        }
        startHeartbeat()
        startAnnouncements()
        val pending = _state.value.pendingAnnouncementId
        if (pending > 0L) openAnnouncement(pending)
        if (_state.value.autoConnect) {
            _state.update { it.copy(autoConnectRequestNonce = System.currentTimeMillis()) }
        }
    }

    fun consumeAutoConnectRequest() {
        _state.update { it.copy(autoConnectRequestNonce = 0L) }
    }

    private fun startAnnouncements() {
        announcements?.cancel()
        announcements = viewModelScope.launch(handler) {
            syncAnnouncements(notify = true)
            while (isActive) {
                val snap = _state.value
                val token = prefs.current().token
                if (snap.boot != Boot.App || snap.apiBase.isBlank() || token.isBlank()) {
                    delay(5_000L)
                    continue
                }
                try {
                    withContext(Dispatchers.IO) {
                        api.streamNotifications(snap.apiBase, token, { isActive && _state.value.boot == Boot.App }) { item ->
                            viewModelScope.launch(handler) { onAnnouncement(item) }
                        }
                    }
                } catch (_: Throwable) {
                    delay(4_000L)
                }
            }
        }
    }

    private suspend fun onAnnouncement(item: com.solanvpn.app.data.NewsItem) {
        val current = _state.value.news
        if (current.none { it.id == item.id }) {
            _state.update { state ->
                val nextNews = listOf(item) + state.news
                state.copy(news = nextNews, unread = nextNews.count { it.id !in state.readNews })
            }
        }
        AnnouncementInbox.deliver(getApplication(), item)
        val stored = prefs.current()
        if (item.id > stored.lastNotified) {
            prefs.update { it[PrefsStore.Keys.lastNotified] = item.id }
        }
    }

    private suspend fun syncAnnouncements(notify: Boolean) {
        val snap = _state.value
        val stored = prefs.current()
        if (snap.apiBase.isBlank() || stored.token.isBlank()) return
        val news = withContext(Dispatchers.IO) { runCatching { api.news(snap.apiBase, stored.token, stored.seenNews) }.getOrNull() } ?: return
        val unread = news.second.count { it.id !in stored.readNews }
        _state.update { it.copy(news = news.second, unread = unread, readNews = stored.readNews) }
        val primed = java.io.File(getApplication<Application>().filesDir, "announcements-delivered.txt")
        val alreadyPrimed = primed.exists() && primed.readText().contains("primed")
        if (!alreadyPrimed) {
            DeliveredAnnouncements.prime(getApplication(), news.second.map { it.id })
        } else if (notify) {
            news.second.sortedBy { it.id }.forEach { AnnouncementInbox.deliver(getApplication(), it) }
        }
        val newest = news.second.maxOfOrNull { it.id } ?: stored.lastNotified
        if (newest > stored.lastNotified) prefs.update { it[PrefsStore.Keys.lastNotified] = newest }
    }

    fun markNewsRead(id: Long) {
        viewModelScope.launch(handler) {
            val next = _state.value.readNews + id
            prefs.update { it[PrefsStore.Keys.readNews] = next.map { value -> value.toString() }.toSet() }
            _state.update { state ->
                state.copy(readNews = next, unread = state.news.count { item -> item.id !in next })
            }
        }
    }

    private fun startHeartbeat() {
        heartbeat?.cancel()
        heartbeat = viewModelScope.launch(handler) {
            while (isActive) {
                val snap = _state.value
                delay(if (snap.phase == VpnPhase.Connected) 30_000L else 20_000L)
                val token = prefs.current().token
                val deviceId = prefs.current().deviceId
                if (snap.apiBase.isBlank() || token.isBlank() || snap.boot != Boot.App) continue
                com.solanvpn.app.vpn.UsageAuth.write(getApplication(), snap.apiBase, token, deviceId)
                val beat = withContext(Dispatchers.IO) {
                    runCatching { com.solanvpn.app.vpn.UsageFlush.report(getApplication()) }.getOrNull()
                }
                if (beat != null && beat.authRejected) {
                    // 401/403: device blocked or session invalid. Stop the tunnel even
                    // though no account payload came back.
                    if (_state.value.phase == VpnPhase.Connected || _state.value.phase == VpnPhase.Connecting) {
                        disconnect()
                    }
                    _state.update { it.copy(error = beat.message.ifBlank { "نشست یا اشتراک شما غیرفعال شده است" }) }
                } else if (beat != null) {
                    val account = beat.account
                    val ledger = com.solanvpn.app.vpn.UsageLedger.read(getApplication())
                    reportedSession = ledger.lifetimeTotal
                    val base = snap.apiBase
                    val servers = if (com.solanvpn.app.vpn.AccountGuard.shouldDisconnect(account.status, beat.disconnect)) {
                        emptyList()
                    } else if (_state.value.servers.isEmpty()) {
                        // Quota/subscription was renewed after the list was cleared:
                        // fetch the servers again instead of staying empty forever.
                        withContext(Dispatchers.IO) {
                            runCatching { serversOrEmpty(base, token) }.getOrDefault(emptyList())
                        }
                    } else {
                        _state.value.servers
                    }
                    cache.save(com.solanvpn.app.data.CachedSession(token, base, account, servers))
                    _state.update {
                        it.copy(
                            account = account,
                            servers = servers,
                            accountFetchedAt = System.currentTimeMillis(),
                            reportedSessionBytes = ledger.lifetimeTotal,
                            unflushedBytes = ledger.unflushed(),
                        )
                    }
                    if (com.solanvpn.app.vpn.AccountGuard.shouldDisconnect(account.status, beat.disconnect) &&
                        (_state.value.phase == VpnPhase.Connected || _state.value.phase == VpnPhase.Connecting)
                    ) {
                        disconnect()
                        _state.update { it.copy(error = com.solanvpn.app.vpn.AccountGuard.message(account.status)) }
                    }
                } else {
                    refreshUsageFromLedger()
                }
            }
        }
    }

    fun connectSelected(mode: String = "proxy", replace: Boolean = false) {
        val snap = _state.value
        val accountStatus = snap.account?.status.orEmpty()
        if (com.solanvpn.app.vpn.AccountGuard.shouldDisconnect(accountStatus, false)) {
            _state.update { it.copy(error = com.solanvpn.app.vpn.AccountGuard.message(accountStatus)) }
            return
        }
        if (!replace && snap.phase == VpnPhase.Connecting) {
            disconnect()
            return
        }
        if (!replace && snap.phase == VpnPhase.Connected) return
        viewModelScope.launch(handler) {
            val current = _state.value
            val server = pickServer(current) ?: run {
                if (_state.value.error.isNullOrBlank()) {
                    _state.update { it.copy(error = "سروری برای اتصال نیست") }
                }
                return@launch
            }
            val link = LinkParser.parse(server.configUri) ?: run {
                _state.update { it.copy(error = "کانفیگ این سرور خوانده نشد") }
                return@launch
            }
            if (current.sanctionedOnly && current.sites.none { it.domain.isNotBlank() }) {
                _state.update { it.copy(error = "سایتی برای حالت فقط سایت‌های تحریمی در پنل ثبت نشده است") }
                return@launch
            }
            val dns = selectedDnsServers(current)
            val domains = if (current.sanctionedOnly) current.sites.map { it.domain }.filter { it.isNotBlank() } else emptyList()
            val config = XrayConfig.proxy(link, dns, domains, current.fragment, current.blockAds, current.lanShareOn(), current.hotspotPort, com.solanvpn.app.vpn.LanAuth.forConfig(getApplication(), current.hotspotPort))
            if (replace) closeSessionForReload()
            sessionKind = mode
            sessionTitle = server.name
            sessionCountry = server.countryCode
            sessionStarted = System.currentTimeMillis()
            lastConnectWasAuto = false
            _state.update {
                it.selectDestinationTab(0).copy(
                    selectedServerId = server.id,
                    error = null,
                    info = if (replace) "تغییر روی اتصال فعال اعمال شد" else it.info,
                )
            }
            vpn.connect(config, mode, server.name, current.excluded.toList(), emptyList(), dns, replace, serverId = server.id, autoSelect = false)
            val routeDomains = current.sites.map { site -> site.domain }.filter { domain -> domain.isNotBlank() }.joinToString(",")
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    prefs.update {
                        it[PrefsStore.Keys.selectedServer] = server.id
                        it[PrefsStore.Keys.dnsServers] = dns.joinToString(",")
                        it[PrefsStore.Keys.routeDomains] = routeDomains
                    }
                }
                runCatching { WidgetController.refreshAll(getApplication()) }
            }
        }
    }

    fun connectDns(replace: Boolean = false) {
        val snap = _state.value
        if (snap.phase == VpnPhase.Disconnecting) return
        if (!replace && (snap.phase == VpnPhase.Connecting || snap.phase == VpnPhase.Connected)) return
        val preset = snap.dns.firstOrNull { it.id == snap.selectedDnsId }
        if (preset == null) {
            _state.update { it.copy(error = "ابتدا یک DNS از فهرست پنل را انتخاب کنید") }
            return
        }
        val servers = listOfNotNull(preset.primary.ifBlank { null }, preset.secondary.ifBlank { null })
        if (servers.isEmpty()) {
            _state.update { it.copy(error = "این DNS آدرس معتبری ندارد") }
            return
        }
        val config = XrayConfig.dnsOnly(servers, snap.lanShareOn(), snap.hotspotPort, com.solanvpn.app.vpn.LanAuth.forConfig(getApplication(), snap.hotspotPort))
        if (replace) closeSessionForReload()
        sessionKind = "dns"
        sessionTitle = preset.name
        sessionCountry = ""
        sessionStarted = System.currentTimeMillis()
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.dnsServers] = servers.joinToString(",") }
        }
        vpn.connect(config, "dns", sessionTitle, snap.excluded.toList(), emptyList(), servers, replace)
        if (replace) _state.update { it.copy(info = "DNS روی اتصال فعال اعمال شد") }
    }

    fun connectLowest(replace: Boolean = false) {
        if (_state.value.testing) return
        val snap = _state.value
        val accountStatus = snap.account?.status.orEmpty()
        if (com.solanvpn.app.vpn.AccountGuard.shouldDisconnect(accountStatus, false)) {
            _state.update { it.copy(error = com.solanvpn.app.vpn.AccountGuard.message(accountStatus)) }
            return
        }
        viewModelScope.launch(handler) {
            val current = _state.value
            val servers = current.servers
            if (servers.isEmpty()) {
                _state.update { it.copy(error = "سروری برای اتصال نیست") }
                return@launch
            }
            if (current.sanctionedOnly && current.sites.none { it.domain.isNotBlank() }) {
                _state.update { it.copy(error = "سایتی برای حالت فقط سایت‌های تحریمی در پنل ثبت نشده است") }
                return@launch
            }
            val initial = bestRespondingServer(servers, current.pings)
                ?: servers.firstOrNull { it.id == current.selectedServerId }
                ?: servers.first()
            val link = LinkParser.parse(initial.configUri)
            val dns = selectedDnsServers(current)
            val domains = if (current.sanctionedOnly) current.sites.map { it.domain }.filter { it.isNotBlank() } else emptyList()
            val config = if (link != null) {
                XrayConfig.proxy(link, dns, domains, current.fragment, current.blockAds, current.lanShareOn(), current.hotspotPort, com.solanvpn.app.vpn.LanAuth.forConfig(getApplication(), current.hotspotPort))
            } else {
                ""
            }
            val shouldReplace = replace || tunnelLive()
            if (shouldReplace) closeSessionForReload()
            sessionKind = "proxy"
            sessionTitle = initial.name
            sessionCountry = initial.countryCode
            sessionStarted = System.currentTimeMillis()
            lastConnectWasAuto = true
            _state.update {
                it.selectDestinationTab(0).copy(
                    smart = false,
                    info = com.solanvpn.app.vpn.BestLocationPolicy.MSG_TESTING,
                    error = null,
                )
            }
            vpn.connect(
                config = config,
                mode = "proxy",
                title = initial.name,
                excluded = current.excluded.toList(),
                allowed = emptyList(),
                dns = dns,
                replace = shouldReplace,
                serverId = initial.id,
                autoSelect = true,
                countryFilter = "",
            )
            val routeDomains = current.sites.map { site -> site.domain }.filter { domain -> domain.isNotBlank() }.joinToString(",")
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    prefs.update {
                        it[PrefsStore.Keys.smart] = false
                        it[PrefsStore.Keys.dnsServers] = dns.joinToString(",")
                        it[PrefsStore.Keys.routeDomains] = routeDomains
                    }
                }
                runCatching { WidgetController.refreshAll(getApplication()) }
            }
        }
    }

    fun connectCountryFastest(code: String) {
        val snap = _state.value
        val accountStatus = snap.account?.status.orEmpty()
        if (com.solanvpn.app.vpn.AccountGuard.shouldDisconnect(accountStatus, false)) {
            _state.update { it.copy(error = com.solanvpn.app.vpn.AccountGuard.message(accountStatus)) }
            return
        }
        val normalized = com.solanvpn.app.util.normalizeCountryCode(code)
        val group = snap.servers.filter {
            com.solanvpn.app.util.normalizeCountryCode(it.countryCode) == normalized
        }
        if (group.isEmpty()) {
            _state.update { it.copy(error = "سروری برای این کشور نیست") }
            return
        }
        viewModelScope.launch(handler) {
            val current = _state.value
            if (current.sanctionedOnly && current.sites.none { it.domain.isNotBlank() }) {
                _state.update { it.copy(error = "سایتی برای حالت فقط سایت‌های تحریمی در پنل ثبت نشده است") }
                return@launch
            }
            val app = getApplication<Application>()
            val nowMs = System.currentTimeMillis()
            val instantNode = withContext(Dispatchers.IO) {
                val netKey = com.solanvpn.app.vpn.NetworkFingerprint.current(app)
                val probeCache = com.solanvpn.app.vpn.ServerProbeCacheStore.load(app, nowMs)
                val blacklisted = com.solanvpn.app.vpn.ServerBlacklistStore.activeIds(app, nowMs)
                com.solanvpn.app.vpn.FastConnectPolicy.pickInstantManualServer(
                    group = group,
                    uiPings = current.pings,
                    cache = probeCache,
                    networkKey = netKey,
                    blacklistedIds = blacklisted,
                    nowMs = nowMs,
                )
            }
            val initial = instantNode ?: bestRespondingServer(group, current.pings) ?: group.first()
            val link = LinkParser.parse(initial.configUri)
            val dns = selectedDnsServers(current)
            val domains = if (current.sanctionedOnly) current.sites.map { it.domain }.filter { it.isNotBlank() } else emptyList()
            val config = if (link != null) {
                XrayConfig.proxy(link, dns, domains, current.fragment, current.blockAds, current.lanShareOn(), current.hotspotPort, com.solanvpn.app.vpn.LanAuth.forConfig(app, current.hotspotPort))
            } else {
                ""
            }
            // When the user already ran ping test (or we have a fresh cached result for this country),
            // connect INSTANTLY without re-probing. Background verify still falls back if data stalls.
            val useInstant = instantNode != null && config.isNotBlank()
            val shouldReplace = tunnelLive()
            if (shouldReplace) closeSessionForReload()
            sessionKind = "proxy"
            sessionTitle = initial.name
            sessionCountry = initial.countryCode
            sessionStarted = System.currentTimeMillis()
            lastConnectWasAuto = !useInstant
            _state.update {
                it.selectDestinationTab(0).copy(
                    selectedServerId = initial.id,
                    info = if (useInstant) null else com.solanvpn.app.vpn.BestLocationPolicy.MSG_TESTING,
                    error = null,
                )
            }
            vpn.connect(
                config = config,
                mode = "proxy",
                title = initial.name,
                excluded = current.excluded.toList(),
                allowed = emptyList(),
                dns = dns,
                replace = shouldReplace,
                serverId = initial.id,
                autoSelect = !useInstant,
                countryFilter = normalized,
            )
            val routeDomains = current.sites.map { site -> site.domain }.filter { domain -> domain.isNotBlank() }.joinToString(",")
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    prefs.update {
                        it[PrefsStore.Keys.selectedServer] = initial.id
                        it[PrefsStore.Keys.dnsServers] = dns.joinToString(",")
                        it[PrefsStore.Keys.routeDomains] = routeDomains
                    }
                }
                runCatching { WidgetController.refreshAll(app) }
            }
        }
    }

    private fun serversOrEmpty(base: String, token: String): List<com.solanvpn.app.data.ServerNode> {
        return try {
            api.servers(base, token)
        } catch (error: com.solanvpn.app.data.ApiException) {
            if (error.status == 403) emptyList() else throw error
        }
    }

    private fun refreshUsageFromLedger() {
        val app = getApplication<Application>()
        val unflushed = com.solanvpn.app.vpn.UsageLedger.read(app).unflushed()
        val cached = cache.load()?.account
        _state.update { state ->
            val account = if (cached != null && cached.usedBytes > (state.account?.usedBytes ?: -1L)) cached else state.account
            state.copy(
                unflushedBytes = unflushed,
                account = account,
                accountFetchedAt = if (account !== state.account) System.currentTimeMillis() else state.accountFetchedAt,
            )
        }
    }

    fun disconnect() {
        connectWatchStarted = 0L
        vpn.disconnect()
        viewModelScope.launch(handler) {
            withContext(Dispatchers.IO) { com.solanvpn.app.vpn.UsageFlush.flush(getApplication()) }
            refreshUsageFromLedger()
        }
        _state.update { it.copy(lastConnected = false) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.lastConnected] = false }
            persistRuntime()
        }
    }

    fun testServers() {
        val servers = _state.value.servers
        if (servers.isEmpty() || _state.value.testing) return
        viewModelScope.launch(handler) {
            measureServers(servers)
        }
    }

    fun testDns(presetId: Long) {
        val preset = _state.value.dns.firstOrNull { it.id == presetId } ?: return
        viewModelScope.launch(handler) {
            _state.update { it.copy(busy = true, selectedDnsId = presetId) }
            prefs.update { it[PrefsStore.Keys.selectedDnsId] = presetId }
            val answer = withContext(Dispatchers.IO) { DnsQuery.lookup(preset.primary) }
            val dnsEntry = mapOf(presetId to if (answer.ok) answer.ms else -1)
            com.solanvpn.app.data.ProcessPingStore.putDns(dnsEntry)
            _state.update {
                val nextDnsPings = it.dnsPings + dnsEntry
                it.copy(
                    busy = false,
                    dnsPings = nextDnsPings,
                    dns = com.solanvpn.app.data.DnsCatalog.sorted(it.dns, nextDnsPings),
                    dnsResult = if (answer.ok) "${preset.name}: ${answer.ms} ms · ${answer.detail}" else "${preset.name}: ${answer.detail}",
                )
            }
            if (tunnelLive()) reloadActiveTunnel()
        }
    }

    fun pingDns() {
        if (_state.value.dnsTesting) return
        viewModelScope.launch(handler) { measureDns() }
    }

    fun chooseBestDns() {
        if (_state.value.dnsTesting) return
        viewModelScope.launch(handler) {
            val pings = measureDns()
            val best = com.solanvpn.app.data.DnsCatalog.fastest(_state.value.dns, pings)
            if (best == null) {
                _state.update { it.copy(error = "هیچ DNS به تست واقعی پاسخ نداد") }
                return@launch
            }
            prefs.update { it[PrefsStore.Keys.selectedDnsId] = best.id }
            _state.update {
                it.copy(
                    selectedDnsId = best.id,
                    dnsResult = "${best.name}: ${pings[best.id]} ms",
                    info = "بهترین DNS انتخاب شد",
                )
            }
            if (tunnelLive()) reloadActiveTunnel()
        }
    }

    private suspend fun measureDns(): Map<Long, Int> {
        val presets = _state.value.dns
        _state.update { it.copy(dnsTesting = true, busy = true) }
        val measured = presets.associate { preset ->
            val answer = withContext(Dispatchers.IO) { DnsQuery.lookup(preset.primary) }
            preset.id to if (answer.ok) answer.ms else -1
        }
        com.solanvpn.app.data.ProcessPingStore.putDns(measured)
        _state.update {
            it.copy(
                dnsTesting = false,
                busy = false,
                dnsPings = measured,
                dns = com.solanvpn.app.data.DnsCatalog.sorted(presets, measured),
                dnsResult = measured.values.filter { ms -> ms >= 0 }.minOrNull()?.let { ms -> "سریع‌ترین پاسخ: $ms ms" }.orEmpty(),
            )
        }
        return measured
    }

    fun toggleFavorite(id: Long) {
        viewModelScope.launch(handler) {
            val next = _state.value.favorites.toMutableSet()
            if (!next.add(id)) next.remove(id)
            prefs.update { it[PrefsStore.Keys.favorites] = next.map { value -> value.toString() }.toSet() }
            _state.update { it.copy(favorites = next) }
        }
    }

    fun selectServerNow(id: Long) {
        _state.update { it.selectDestinationTab(0).copy(selectedServerId = id, smart = false) }
        viewModelScope.launch(handler) {
            prefs.update {
                it[PrefsStore.Keys.selectedServer] = id
                it[PrefsStore.Keys.smart] = false
            }
            WidgetController.refreshAll(getApplication())
        }
    }

    fun chooseServer(id: Long) {
        val switching = tunnelLive() && _state.value.selectedServerId != id
        viewModelScope.launch(handler) {
            prefs.update {
                it[PrefsStore.Keys.selectedServer] = id
                it[PrefsStore.Keys.smart] = false
            }
            _state.update { it.selectDestinationTab(0).copy(selectedServerId = id, smart = false) }
            WidgetController.refreshAll(getApplication())
            if (switching) connectSelected("proxy", replace = true)
        }
    }

    fun enableSmart() {
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.smart] = true }
            _state.update { it.copy(smart = true) }
            testServers()
        }
    }

    fun toggleExcluded(packageName: String) {
        viewModelScope.launch(handler) {
            val next = _state.value.excluded.toMutableSet()
            if (!next.add(packageName)) next.remove(packageName)
            prefs.update { it[PrefsStore.Keys.excluded] = next }
            _state.update { it.copy(excluded = next) }
            if (tunnelLive()) reloadActiveTunnel()
        }
    }

    fun loadApps() {
        viewModelScope.launch(handler) {
            val apps = withContext(Dispatchers.IO) { installedApps() }
            _state.update { it.copy(apps = apps) }
        }
    }

    fun setAutoConnect(on: Boolean) {
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.autoConnect] = on }
            _state.update { it.copy(autoConnect = on) }
        }
    }

    fun setSanctioned(on: Boolean) {
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.sanctioned] = on }
            _state.update { it.copy(sanctionedOnly = on) }
            if (tunnelLive() && _state.value.vpnMode != "dns") reloadActiveTunnel()
        }
    }

    private fun tunnelLive(): Boolean {
        val phase = _state.value.phase
        return phase == VpnPhase.Connected || phase == VpnPhase.Connecting
    }

    private fun reloadActiveTunnel() {
        if (!tunnelLive()) return
        if (_state.value.vpnMode == "dns") connectDns(replace = true) else connectSelected("proxy", replace = true)
    }

    private suspend fun measureServers(servers: List<ServerNode>): Map<Long, Int> {
        if (servers.isEmpty()) return emptyMap()
        _state.update { it.copy(testing = true, pingDone = 0, pingTotal = servers.size, error = null) }
        val measured = java.util.concurrent.ConcurrentHashMap<Long, Int>()
        val done = AtomicInteger(0)
        val lastUiFlush = java.util.concurrent.atomic.AtomicLong(0L)
        pinger.pingAll(servers.map { PingTarget(it.id, it.host, if (it.port > 0) it.port else 443) }) { id, result ->
            measured[id] = result.ms
            val finished = done.incrementAndGet()
            val now = android.os.SystemClock.elapsedRealtime()
            val prev = lastUiFlush.get()
            if (finished == servers.size || (now - prev >= 100L && lastUiFlush.compareAndSet(prev, now))) {
                val snapshot = HashMap(measured)
                com.solanvpn.app.data.ProcessPingStore.putServers(snapshot)
                _state.update { state ->
                    state.copy(pings = state.pings + snapshot, pingDone = finished)
                }
            }
        }
        val finalSnapshot = HashMap(measured)
        com.solanvpn.app.data.ProcessPingStore.putServers(finalSnapshot)
        _state.update { state ->
            state.copy(testing = false, pings = state.pings + finalSnapshot, pingDone = servers.size, pingTotal = servers.size)
        }
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()
            val netKey = com.solanvpn.app.vpn.NetworkFingerprint.current(app)
            com.solanvpn.app.vpn.ServerProbeCacheStore.update(app) { cache ->
                cache.recordTcpPings(netKey, finalSnapshot, System.currentTimeMillis())
            }
        }
        return finalSnapshot
    }

    private fun closeSessionForReload() {
        if (sessionStarted <= 0L) return
        val snap = _state.value
        history.add(
            HistoryEntry(
                id = System.currentTimeMillis(),
                kind = sessionKind,
                title = sessionTitle.ifBlank { snap.vpnTitle },
                country = sessionCountry,
                startedAt = sessionStarted,
                durationMs = System.currentTimeMillis() - sessionStarted,
                ping = snap.pings[snap.selectedServerId] ?: -1,
                up = snap.up,
                down = snap.down,
            ),
        )
        sessionStarted = 0L
        reloading = true
        _state.update { it.copy(history = history.read()) }
    }

    fun setOverlay(on: Boolean, seconds: Int = _state.value.overlaySeconds, host: String = _state.value.overlayHost) {
        viewModelScope.launch(handler) {
            val app = getApplication<Application>()
            val cleanSeconds = com.solanvpn.app.vpn.OverlayPing.cleanInterval(seconds)
            val cleanHost = com.solanvpn.app.vpn.OverlayPing.targetOf(host).host
            if (on && Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(app)) {
                overlayAwaitingPermission = true
                prefs.update {
                    it[PrefsStore.Keys.overlay] = true
                    it[PrefsStore.Keys.overlaySeconds] = cleanSeconds
                    it[PrefsStore.Keys.overlayHost] = cleanHost
                }
                _state.update {
                    it.copy(
                        overlay = true,
                        overlaySeconds = cleanSeconds,
                        overlayHost = cleanHost,
                        error = "برای حباب پینگ، اجازهٔ نمایش روی برنامه‌ها را بده. بعد از برگشتن، حباب خودش روشن می‌شود.",
                    )
                }
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(intent)
                return@launch
            }
            prefs.update {
                it[PrefsStore.Keys.overlay] = on
                it[PrefsStore.Keys.overlaySeconds] = cleanSeconds
                it[PrefsStore.Keys.overlayHost] = cleanHost
            }
            _state.update { it.copy(overlay = on, overlaySeconds = cleanSeconds, overlayHost = cleanHost) }
            val intent = Intent(app, PingOverlayService::class.java)
            if (on) {
                intent.action = PingOverlayService.ACTION_REFRESH
                intent.putExtra(PingOverlayService.EXTRA_HOST, cleanHost)
                intent.putExtra(PingOverlayService.EXTRA_SECONDS, cleanSeconds)
                try {
                    if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
                } catch (error: Throwable) {
                    _state.update { it.copy(error = error.message ?: "حباب پینگ روشن نشد") }
                }
            } else {
                app.stopService(intent)
                com.solanvpn.app.vpn.OverlayState.publish(
                    com.solanvpn.app.vpn.OverlayLive(enabled = false, running = false, intervalSec = cleanSeconds, target = cleanHost),
                )
            }
        }
    }

    fun revokeDevice(deviceRowId: Long) {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            withContext(Dispatchers.IO) { api.revokeDevice(snap.apiBase, token, deviceRowId) }
            _state.update { state ->
                state.copy(
                    devices = com.solanvpn.app.data.DeviceAccess.markRevoked(state.devices, deviceRowId),
                    info = "دستگاه مسدود شد",
                )
            }
            val devices = withContext(Dispatchers.IO) { runCatching { api.devices(snap.apiBase, token) }.getOrDefault(_state.value.devices) }
            _state.update { it.copy(devices = devices) }
        }
    }

    fun unblockDevice(deviceRowId: Long) {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            try {
                withContext(Dispatchers.IO) { api.unblockDevice(snap.apiBase, token, deviceRowId) }
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "رفع مسدودیت انجام نشد") }
                return@launch
            }
            _state.update { state ->
                state.copy(
                    devices = com.solanvpn.app.data.DeviceAccess.markUnblocked(state.devices, deviceRowId),
                    info = "مسدودیت دستگاه برداشته شد",
                )
            }
            val devices = withContext(Dispatchers.IO) { runCatching { api.devices(snap.apiBase, token) }.getOrDefault(_state.value.devices) }
            _state.update { it.copy(devices = devices) }
        }
    }

    fun makeLinkCode() {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            val code = withContext(Dispatchers.IO) { api.linkCode(snap.apiBase, token) }
            _state.update { it.copy(linkCode = code, info = "کد ۱۵ دقیقه معتبر است") }
        }
    }

    fun markNewsSeen() {
        val current = _state.value
        val allIds = current.news.map { it.id }
        val nextRead = current.readNews + allIds
        val newest = allIds.maxOrNull() ?: 0L
        _state.update { state ->
            state.copy(
                readNews = nextRead,
                unread = state.news.count { item -> item.id !in nextRead },
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                prefs.update {
                    it[PrefsStore.Keys.seenNews] = newest
                    it[PrefsStore.Keys.readNews] = nextRead.map { value -> value.toString() }.toSet()
                }
            }
        }
    }

    fun sendSupport() {
        val snap = _state.value
        if (snap.supportBody.isBlank()) return
        viewModelScope.launch(handler) {
            val token = prefs.current().token
            val ticket = withContext(Dispatchers.IO) {
                if (snap.openTicketId > 0L) api.replyTicket(snap.apiBase, token, snap.openTicketId, snap.supportBody.trim())
                else api.openTicket(snap.apiBase, token, snap.supportTopic, snap.supportBody.trim())
            }
            val tickets = withContext(Dispatchers.IO) { api.tickets(snap.apiBase, token) }
            _state.update { it.copy(tickets = tickets, supportBody = "", openTicketId = ticket.id, info = "پیام ارسال شد") }
        }
    }

    fun clearHistory() {
        history.clear()
        _state.update { it.copy(history = emptyList()) }
    }

    private suspend fun pickServer(snap: UiState): ServerNode? {
        if (!snap.smart) return snap.servers.firstOrNull { it.id == snap.selectedServerId } ?: snap.servers.firstOrNull()
        val pool = snap.servers
        if (pool.isEmpty()) return null
        val results = measureServers(pool)
        val best = bestRespondingServer(pool, results)
        if (best == null) {
            _state.update { it.copy(error = "هیچ سروری به تست پینگ پاسخ نداد") }
        }
        return best
    }

    private fun selectedDnsServers(snap: UiState): List<String> {
        val preset = snap.dns.firstOrNull { it.id == snap.selectedDnsId } ?: snap.dns.firstOrNull()
        return listOfNotNull(preset?.primary?.ifBlank { null }, preset?.secondary?.ifBlank { null })
    }

    private fun installedApps(): List<AppInfo> {
        val pm = getApplication<Application>().packageManager
        val selfPkg = getApplication<Application>().packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }
        val seen = LinkedHashMap<String, AppInfo>()
        for (ri in resolved) {
            val ai = ri.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName
            if (pkg.isBlank() || pkg == selfPkg || seen.containsKey(pkg)) continue
            val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
            val label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pkg)
            seen[pkg] = AppInfo(pkg, label, system)
        }
        return seen.values.sortedBy { it.label }
    }

    private fun deviceModel(): String = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").take(120)

    fun setLanguage(code: String) {
        val clean = if (code == "en" || code == "ar") code else "fa"
        L10n.applyLanguage(clean)
        _state.update { it.copy(language = clean) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.language] = clean }
            WidgetController.refreshAll(getApplication())
        }
    }

    fun setTheme(theme: String) {
        val clean = if (theme in setOf("cosmic", "sunset", "aurora", "ocean", "clock")) theme else "cosmic"
        Solan.apply(clean)
        _state.update { it.copy(theme = clean) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.theme] = clean }
        }
    }

    fun openGuide() {
        _state.update { it.copy(guideOpen = true, guideStep = 0) }
    }

    fun guideNext() {
        val step = _state.value.guideStep
        if (step >= GUIDE_STEP_COUNT - 1) closeGuide()
        else _state.update { it.copy(guideStep = step + 1) }
    }

    fun guideBack() {
        val step = _state.value.guideStep
        if (step <= 0) closeGuide()
        else _state.update { it.copy(guideStep = step - 1) }
    }

    fun closeGuide() {
        _state.update { it.copy(guideOpen = false, guideStep = 0, guideSeen = true) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.guideSeen] = true }
        }
    }

    fun syncFromWidget() {
        viewModelScope.launch(handler) {
            val stored = prefs.current()
            _state.update { it.copy(selectedServerId = stored.selectedServer, smart = stored.smart) }
            vpn.refreshFromDisk()
        }
    }

    private fun persistRuntime() {
        val snap = _state.value
        com.solanvpn.app.data.VpnRuntime.write(
            getApplication(),
            com.solanvpn.app.data.VpnRuntimePrefs(
                fragment = snap.fragment,
                blockAds = snap.blockAds,
                reconnectDrop = snap.reconnectDrop,
                failover = snap.failover,
                pingAlert = snap.pingAlert,
                notifyChrono = snap.notifyChrono,
                notifySpeed = snap.notifySpeed,
                statusIcon = snap.brandIcon,
                bootReconnect = snap.bootReconnect,
                lastConnected = snap.lastConnected || snap.phase == VpnPhase.Connected,
            ),
        )
        if (snap.phase != VpnPhase.Connected && snap.phase != VpnPhase.Connecting) return
        val intent = Intent().setClassName(getApplication<Application>(), VpnBridge.SERVICE)
            .setAction(com.solanvpn.app.vpn.SolanVpnService.ACTION_REFRESH)
        try {
            getApplication<Application>().startService(intent)
        } catch (_: Throwable) {
        }
    }

    fun setBootReconnect(on: Boolean) {
        _state.update { it.copy(bootReconnect = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.bootReconnect] = on }
            persistRuntime()
        }
    }

    fun setFragment(level: String) {
        val clean = if (level in setOf("off", "mild", "strong", "very")) level else "off"
        _state.update { it.copy(fragment = clean) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.fragment] = clean }
            persistRuntime()
            if (tunnelLive() && _state.value.vpnMode != "dns") reloadActiveTunnel()
        }
    }

    fun setReconnectDrop(on: Boolean) {
        _state.update { it.copy(reconnectDrop = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.reconnectDrop] = on }
            persistRuntime()
        }
    }

    fun setFailover(on: Boolean) {
        _state.update { it.copy(failover = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.failover] = on }
            persistRuntime()
        }
    }

    fun setPingAlert(on: Boolean) {
        _state.update { it.copy(pingAlert = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.pingAlert] = on }
            persistRuntime()
        }
    }

    fun setBlockAds(on: Boolean) {
        _state.update { it.copy(blockAds = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.blockAds] = on }
            persistRuntime()
            if (tunnelLive() && _state.value.vpnMode != "dns") reloadActiveTunnel()
        }
    }

    fun setNotifyChrono(on: Boolean) {
        _state.update { it.copy(notifyChrono = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.notifyChrono] = on }
            persistRuntime()
        }
    }

    fun setNotifySpeed(on: Boolean) {
        _state.update { it.copy(notifySpeed = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.notifySpeed] = on }
            persistRuntime()
        }
    }

    fun setHotspotProxy(on: Boolean) {
        _state.update { it.copy(hotspotProxyEnabled = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.hotspotProxyEnabled] = on }
            persistRuntime()
            refreshHotspotNow()
            if (tunnelLive()) {
                reloadActiveTunnel()
                delay(900)
                refreshHotspotNow()
            }
        }
    }

    fun refreshHotspot() {
        viewModelScope.launch(handler) { refreshHotspotNow() }
    }

    private fun refreshHotspotNow() {
        val ip = com.solanvpn.app.vpn.LanAddress.current().orEmpty()
        val port = _state.value.hotspotPort
        val mixedOpen = com.solanvpn.app.vpn.LanAddress.portOpen(port)
        val hotspotUp = com.solanvpn.app.vpn.LanAddress.hotspotUp() || _state.value.localHotspotOn
        val before = _state.value.lanShareOn()
        val clients = if (_state.value.lanShareOn() || _state.value.localHotspotOn || hotspotUp) {
            com.solanvpn.app.vpn.HotspotClients.current(lanPort = port)
        } else {
            emptyList()
        }
        _state.update {
            it.copy(
                hotspotIp = ip,
                hotspotHttpOpen = mixedOpen,
                hotspotSocksOpen = mixedOpen,
                hotspotUp = hotspotUp,
                hotspotClients = clients,
            )
        }
        val after = _state.value.lanShareOn()
        if (before != after && tunnelLive()) {
            reloadActiveTunnel()
        }
    }

    fun setHotspotAuto(on: Boolean) {
        _state.update { it.copy(hotspotAuto = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.hotspotAuto] = on }
            refreshHotspotNow()
            if (tunnelLive()) reloadActiveTunnel()
        }
    }

    fun setHotspotAlwaysOn(on: Boolean) {
        _state.update { it.copy(hotspotAlwaysOn = on) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.hotspotAlwaysOn] = on }
            refreshHotspotNow()
            if (tunnelLive()) reloadActiveTunnel()
        }
    }

    fun setHotspotPort(raw: String) {
        val port = com.solanvpn.app.vpn.HotspotShare.validPort(raw)
        if (port == null) {
            _state.update { it.copy(error = "پورت باید عددی بین ۱۰۲۴ تا ۶۵۵۳۵ باشد") }
            return
        }
        _state.update { it.copy(hotspotPort = port) }
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.hotspotPort] = port }
            refreshHotspotNow()
            if (tunnelLive()) {
                reloadActiveTunnel()
                delay(900)
                refreshHotspotNow()
            }
        }
    }

    fun startLocalHotspot() {
        if (_state.value.localHotspotBusy) return
        _state.update { it.copy(localHotspotBusy = true) }
        localHotspot.start(
            onStarted = { ssid, password ->
                _state.update {
                    it.copy(
                        localHotspotOn = true,
                        localHotspotBusy = false,
                        localHotspotSsid = ssid,
                        localHotspotPassword = password,
                    )
                }
                refreshHotspot()
            },
            onStopped = {
                _state.update {
                    it.copy(localHotspotOn = false, localHotspotBusy = false, localHotspotSsid = "", localHotspotPassword = "")
                }
                refreshHotspot()
            },
            onFailed = { message ->
                _state.update { it.copy(localHotspotOn = false, localHotspotBusy = false, error = message) }
            },
        )
    }

    fun stopLocalHotspot() {
        localHotspot.stop()
        _state.update {
            it.copy(localHotspotOn = false, localHotspotBusy = false, localHotspotSsid = "", localHotspotPassword = "")
        }
        refreshHotspot()
    }

    fun setBrandIcon(id: String) {
        val clean = com.solanvpn.app.ui.BrandIcons.of(id).id
        _state.update { it.copy(brandIcon = clean) }
        com.solanvpn.app.LauncherIcons.apply(getApplication(), clean)
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.brandIcon] = clean }
            persistRuntime()
        }
    }

    fun setCrashAutoSend(on: Boolean) {
        viewModelScope.launch(handler) {
            prefs.update { it[PrefsStore.Keys.crashAutoSend] = on }
            _state.update { it.copy(crashAutoSend = on) }
            if (on) flushPendingReports()
        }
    }

    fun clearDiagnostics() {
        diagnostics.clearLog()
        refreshDiagnostics()
        _state.update { it.copy(info = "گزارش خطا پاک شد") }
    }

    fun sendDiagnostics() {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val logs = diagnostics.logText()
            if (logs.isBlank()) {
                _state.update { it.copy(error = "گزارشی برای ارسال نیست") }
                return@launch
            }
            if (snap.apiBase.isBlank()) {
                _state.update { it.copy(error = "آدرس سرور تنظیم نشده است") }
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    api.submitReport(
                        snap.apiBase,
                        "manual",
                        "گزارش خطای کاربر",
                        logs,
                        DiagnosticStore.deviceModel(),
                        DiagnosticStore.androidVersion(),
                        appVersion(),
                        snap.account?.username.orEmpty(),
                    )
                }
                _state.update { it.copy(info = "گزارش برای پشتیبانی فرستاده شد") }
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "ارسال گزارش ناموفق بود") }
            }
        }
    }

    fun requestReseller() {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            withContext(Dispatchers.IO) { api.requestReseller(snap.apiBase, token, deviceModel()) }
            _state.update { it.copy(info = "درخواست نمایندگی برای مدیر ثبت شد") }
        }
    }

    fun applyReferralCode() {
        viewModelScope.launch(handler) {
            val snap = _state.value
            val token = prefs.current().token
            if (snap.referralDraft.isBlank()) {
                _state.update { it.copy(error = "کد معرف را وارد کنید") }
                return@launch
            }
            val account = withContext(Dispatchers.IO) { api.applyReferral(snap.apiBase, token, snap.referralDraft.trim()) }
            _state.update { it.copy(account = account, referralDraft = "", info = "کد معرف ثبت شد") }
        }
    }

    fun refreshPermissions() {
        val app = getApplication<Application>()
        val notifications = if (Build.VERSION.SDK_INT < 33) {
            true
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        val vpnGranted = android.net.VpnService.prepare(app) == null
        val overlayGranted = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(app)
        _state.update {
            it.copy(
                notificationsGranted = notifications,
                vpnGranted = vpnGranted,
                overlayGranted = overlayGranted,
            )
        }
    }

    private fun refreshDiagnostics() {
        val crash = diagnostics.latestCrash()
        _state.update {
            it.copy(
                crashSummary = crash?.summary.orEmpty(),
                crashAt = crash?.at ?: 0L,
                diagnosticLog = diagnostics.logText(),
            )
        }
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (_state.value.updateChecking || _state.value.updateDownloading) return
        viewModelScope.launch(handler) {
            if (!silent) {
                _state.update { it.copy(updateChecking = true, updateStatus = "در حال بررسی به‌روزرسانی...") }
            }
            val base = _state.value.apiBase.ifBlank { prefs.current().apiBase }.ifBlank { "https://solan.mehransrv.ir" }
            val result = withContext(Dispatchers.IO) { runCatching { api.fetchAppUpdate(base) } }
            result.onSuccess { remote ->
                val available = AppUpdater.isUpdateAvailable(appVersionCode(), remote)
                _state.update {
                    it.copy(
                        updateChecking = false,
                        updateInfo = if (available) remote else null,
                        updateStatus = when {
                            available -> "نسخهٔ جدید ${remote.versionName} موجود است"
                            silent -> it.updateStatus
                            else -> "برنامه به‌روز است"
                        },
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        updateChecking = false,
                        updateStatus = if (silent) it.updateStatus else (err.message ?: "خطا در بررسی به‌روزرسانی"),
                    )
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = _state.value.updateInfo ?: return
        val outcome = runCatching { AppUpdater.openDownloadInBrowser(getApplication(), info.downloadUrl) }
        outcome.onSuccess {
            val msg = "لینک دانلود نسخهٔ جدید در مرورگر باز شد"
            _state.update { it.copy(updateStatus = msg, info = msg) }
        }.onFailure { err ->
            val msg = err.message ?: "باز کردن لینک دانلود ناموفق بود"
            _state.update { it.copy(updateStatus = msg, error = msg) }
        }
    }

    private fun recordConnectionFailure(message: String) {
        val summary = LogSanitizer.sanitize(message, 240)
        if (!errorReportPolicy.shouldReport(summary, System.currentTimeMillis())) return
        val snap = _state.value
        val vpnNow = vpn.status.value
        val elapsed = if (connectWatchStarted > 0L) (System.currentTimeMillis() - connectWatchStarted).coerceAtLeast(0L) else -1L
        val currentEvent = ErrorReportPolicy.formatConnectEvent(
            stage = "vm_connection_failure",
            phase = vpnNow.phase.name,
            attemptId = vpnNow.attemptId,
            elapsedMs = elapsed,
            detail = "mode=${snap.vpnMode} serverId=${vpnNow.serverId} msg=$summary",
        )
        DiagnosticStore.append(getApplication(), currentEvent)
        val realLogs = ErrorReportPolicy.buildReportLogs(summary, diagnostics.logText(), currentEvent = currentEvent)
        diagnostics.record(
            type = "error",
            summary = summary,
            logs = realLogs,
            deviceModel = DiagnosticStore.deviceModel(),
            androidVersion = DiagnosticStore.androidVersion(),
            appVersion = appVersion(),
        )
        refreshDiagnostics()
        if (_state.value.crashAutoSend) {
            viewModelScope.launch(handler) { flushPendingReports() }
        }
    }

    private suspend fun flushPendingReports() = reportFlushMutex.withLock {
        if (!_state.value.crashAutoSend) return@withLock
        val base = _state.value.apiBase.ifBlank { prefs.current().apiBase }
        if (base.isBlank()) return@withLock
        val pending = diagnostics.pending()
        if (pending.isEmpty()) return@withLock
        val sent = mutableSetOf<String>()
        pending.forEach { report ->
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    api.submitReport(
                        base,
                        report.type,
                        report.summary,
                        report.logs,
                        report.deviceModel,
                        report.androidVersion,
                        report.appVersion,
                        _state.value.account?.username.orEmpty(),
                    )
                }.isSuccess
            }
            if (ok) sent.add(report.id)
        }
        if (sent.isNotEmpty()) diagnostics.markSent(sent)
    }

    private fun appVersion(): String = runCatching {
        getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { BuildConfig.VERSION_NAME }

    private fun appVersionCode(): Int = runCatching {
        val info = getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    }.getOrDefault(BuildConfig.VERSION_CODE)

    override fun onCleared() {
        announcements?.cancel()
        localHotspot.stop()
        vpn.unbind()
        super.onCleared()
    }
}
