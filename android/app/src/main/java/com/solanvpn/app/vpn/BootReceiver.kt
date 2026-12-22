package com.solanvpn.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import com.solanvpn.app.data.CacheStore
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.data.VpnFiles
import com.solanvpn.app.data.VpnRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BootReconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        Thread({
            try {
                val prefs = runBlocking { PrefsStore(context).flow.first() }
                val runtime = VpnRuntime.read(context)
                val enabled = prefs.bootReconnect
                val previouslyConnected = prefs.lastConnected || runtime.lastConnected
                if (!enabled || !previouslyConnected) return@Thread
                if (VpnService.prepare(context) != null) return@Thread
                val session = CacheStore(context).load() ?: return@Thread
                val server = session.servers.firstOrNull { it.id == prefs.selectedServer } ?: session.servers.firstOrNull() ?: return@Thread
                val link = LinkParser.parse(server.configUri) ?: return@Thread
                val dns = prefs.dnsServers
                val domains = if (prefs.sanctionedOnly) prefs.routeDomains else emptyList()
                if (prefs.sanctionedOnly && domains.isEmpty()) return@Thread
                val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, prefs.allowLan(LanAddress.hotspotUp()), prefs.hotspotPort)
                VpnFiles.writeDesired(context, config, "proxy", server.name, prefs.excluded.toList(), emptyList(), dns)
                val start = Intent().setClassName(context, VpnBridge.SERVICE)
                try {
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(start) else context.startService(start)
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }, "solan-boot").start()
    }
}
