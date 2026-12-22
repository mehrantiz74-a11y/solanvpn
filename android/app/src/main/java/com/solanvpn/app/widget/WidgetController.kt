package com.solanvpn.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.solanvpn.app.MainActivity
import com.solanvpn.app.R
import com.solanvpn.app.data.CacheStore
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.data.VpnFiles
import com.solanvpn.app.ui.L10n
import com.solanvpn.app.util.normalizeCountryCode
import com.solanvpn.app.util.persianCountryName
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.PingTarget
import com.solanvpn.app.vpn.PingTester
import com.solanvpn.app.vpn.VpnBridge
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.VpnStatusStore
import com.solanvpn.app.vpn.XrayConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

data class WidgetSnapshot(
    val language: String,
    val phase: VpnPhase,
    val status: String,
    val country: String,
    val hint: String,
    val rtl: Boolean,
)

object WidgetController {
    const val ACTION_TOGGLE = "com.solanvpn.app.WIDGET_TOGGLE"
    const val ACTION_PREV = "com.solanvpn.app.WIDGET_PREV"
    const val ACTION_NEXT = "com.solanvpn.app.WIDGET_NEXT"
    const val ACTION_AUTO = "com.solanvpn.app.WIDGET_AUTO"
    const val ACTION_CHANGED = "com.solanvpn.app.WIDGET_CHANGED"
    const val EXTRA_WIDGET = "widget_action"

    fun snapshot(context: Context): WidgetSnapshot {
        val prefs = runBlocking { PrefsStore(context).flow.first() }
        L10n.applyLanguage(prefs.language)
        val session = CacheStore(context).load()
        val servers = session?.servers.orEmpty()
        val selected = servers.firstOrNull { it.id == prefs.selectedServer } ?: servers.firstOrNull()
        val country = selected?.let {
            L10n.tr(persianCountryName(it.countryCode, it.countryName))
        } ?: L10n.tr(if (session == null) "اول وارد حساب شو" else "سروری ذخیره نشده")
        val disk = VpnStatusStore.read(context)
        val osVpn = VpnStatusStore.osHasVpn(context)
        val phase = when {
            disk?.phase == VpnPhase.Connected && !osVpn -> VpnPhase.Disconnected
            disk != null -> disk.phase
            osVpn -> VpnPhase.Connected
            else -> VpnPhase.Disconnected
        }
        val status = when (phase) {
            VpnPhase.Connected -> L10n.tr("متصل · برای قطع بزن") + (disk?.title?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            VpnPhase.Connecting, VpnPhase.Disconnecting -> L10n.tr("در حال اتصال...")
            else -> L10n.tr("قطع · برای اتصال بزن")
        }
        return WidgetSnapshot(
            language = prefs.language,
            phase = phase,
            status = status,
            country = country,
            hint = L10n.tr("کشور را با فلش‌ها عوض کن یا «خودکار» را بزن"),
            rtl = prefs.language != "en",
        )
    }

    fun bind(context: Context, views: RemoteViews, widgetId: Int) {
        val snap = snapshot(context)
        views.setTextViewText(R.id.widget_title, L10n.tr("صولان وی‌پی‌ان"))
        views.setTextViewText(R.id.widget_status, snap.status)
        views.setTextViewText(R.id.widget_country, snap.country)
        views.setTextViewText(R.id.widget_hint, snap.hint)
        views.setTextViewText(R.id.widget_auto, L10n.tr("خودکار"))
        views.setInt(R.id.widget_root, "setLayoutDirection", if (snap.rtl) android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR)
        views.setOnClickPendingIntent(R.id.widget_power, actionIntent(context, ACTION_TOGGLE, widgetId))
        views.setOnClickPendingIntent(R.id.widget_prev, actionIntent(context, ACTION_PREV, widgetId + 11))
        views.setOnClickPendingIntent(R.id.widget_next, actionIntent(context, ACTION_NEXT, widgetId + 23))
        views.setOnClickPendingIntent(R.id.widget_auto, actionIntent(context, ACTION_AUTO, widgetId + 37))
        views.setOnClickPendingIntent(R.id.widget_title, openApp(context, widgetId + 51))
    }

    fun handle(context: Context, action: String) {
        when (action) {
            ACTION_TOGGLE -> toggle(context)
            ACTION_PREV -> cycle(context, -1)
            ACTION_NEXT -> cycle(context, 1)
            ACTION_AUTO -> autoBest(context)
        }
        refreshAll(context)
        context.sendBroadcast(Intent(ACTION_CHANGED).setPackage(context.packageName))
    }

    fun toggle(context: Context) {
        val phase = snapshot(context).phase
        if (phase == VpnPhase.Connected || phase == VpnPhase.Connecting) {
            disconnect(context)
            return
        }
        if (VpnService.prepare(context) != null) {
            openForPermission(context, "connect")
            return
        }
        connectSelected(context, replace = false)
    }

    fun cycle(context: Context, delta: Int) {
        val prefs = runBlocking { PrefsStore(context).flow.first() }
        val servers = CacheStore(context).load()?.servers.orEmpty()
        if (servers.isEmpty()) {
            openForPermission(context, "open")
            return
        }
        val countries = servers.map { normalizeCountryCode(it.countryCode) }.distinct()
        val current = servers.firstOrNull { it.id == prefs.selectedServer } ?: servers.first()
        val index = countries.indexOf(normalizeCountryCode(current.countryCode)).let { if (it < 0) 0 else it }
        val nextCode = countries[(index + delta).mod(countries.size)]
        val next = pickCountryServer(servers, nextCode) ?: return
        runBlocking {
            PrefsStore(context).update {
                it[PrefsStore.Keys.selectedServer] = next.id
                it[PrefsStore.Keys.smart] = false
            }
        }
        val phase = snapshot(context).phase
        if (phase == VpnPhase.Connected || phase == VpnPhase.Connecting) {
            if (VpnService.prepare(context) != null) openForPermission(context, "connect")
            else connectSelected(context, replace = true)
        }
    }

    fun autoBest(context: Context) {
        val servers = CacheStore(context).load()?.servers.orEmpty()
        if (servers.isEmpty()) {
            openForPermission(context, "open")
            return
        }
        if (VpnService.prepare(context) != null) {
            openForPermission(context, "auto")
            return
        }
        val tester = PingTester()
        val pings = mutableMapOf<Long, Int>()
        runBlocking {
            tester.pingAll(servers.map { PingTarget(it.id, it.host, if (it.port > 0) it.port else 443) }) { id, result ->
                pings[id] = result.ms
            }
        }
        val best = servers.mapNotNull { node -> pings[node.id]?.takeIf { it >= 0 }?.let { node to it } }.minByOrNull { it.second }?.first
            ?: return
        runBlocking {
            PrefsStore(context).update {
                it[PrefsStore.Keys.selectedServer] = best.id
                it[PrefsStore.Keys.smart] = false
            }
        }
        val live = snapshot(context).phase == VpnPhase.Connected || snapshot(context).phase == VpnPhase.Connecting
        connectSelected(context, replace = live)
    }

    fun connectSelected(context: Context, replace: Boolean) {
        val prefs = runBlocking { PrefsStore(context).flow.first() }
        val session = CacheStore(context).load() ?: return
        val server = session.servers.firstOrNull { it.id == prefs.selectedServer } ?: session.servers.firstOrNull() ?: return
        val link = LinkParser.parse(server.configUri) ?: return
        val dns = prefs.dnsServers
        val domains = if (prefs.sanctionedOnly) prefs.routeDomains else emptyList()
        if (prefs.sanctionedOnly && domains.isEmpty()) return
        val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, prefs.allowLan(com.solanvpn.app.vpn.LanAddress.hotspotUp()), prefs.hotspotPort)
        VpnFiles.writeDesired(context, config, "proxy", server.name, prefs.excluded.toList(), emptyList(), dns)
        val start = Intent().setClassName(context, VpnBridge.SERVICE)
        if (replace) start.action = com.solanvpn.app.vpn.SolanVpnService.ACTION_CONNECT
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(start) else context.startService(start)
        } catch (_: Throwable) {
        }
    }

    fun disconnect(context: Context) {
        VpnFiles.clearDesired(context)
        val stop = Intent().setClassName(context, VpnBridge.SERVICE).setAction(VpnBridge.STOP)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(stop) else context.startService(stop)
        } catch (_: Throwable) {
        }
    }

    fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, SolanVpnWidgetProvider::class.java))
        if (ids.isNotEmpty()) {
            val intent = Intent(context, SolanVpnWidgetProvider::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            context.sendBroadcast(intent)
        }
        try {
            TileService.requestListeningState(context, ComponentName(context, SolanVpnTileService::class.java))
        } catch (_: Throwable) {
        }
    }

    private fun pickCountryServer(servers: List<ServerNode>, code: String): ServerNode? {
        val group = servers.filter { normalizeCountryCode(it.countryCode) == code }
        return group.firstOrNull { it.recommended } ?: group.firstOrNull()
    }

    private fun actionIntent(context: Context, action: String, request: Int): PendingIntent {
        val intent = Intent(context, SolanVpnWidgetProvider::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openApp(context: Context, request: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openForPermission(context: Context, action: String) {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_WIDGET, action)
        context.startActivity(intent)
    }
}
