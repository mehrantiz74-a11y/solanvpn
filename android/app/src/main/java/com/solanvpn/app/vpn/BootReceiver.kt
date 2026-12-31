package com.solanvpn.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.UserManager
import com.solanvpn.app.data.CacheStore
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.data.VpnFiles
import com.solanvpn.app.data.VpnRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BootReconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (!handlesAction(action)) return
        val pending = goAsync()
        Thread({
            try {
                // Announcements are independent of the VPN reconnect settings.
                try {
                    val locked = action == Intent.ACTION_LOCKED_BOOT_COMPLETED &&
                        (context.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked != true
                    // Before the first unlock, credential storage is unavailable.
                    // BOOT_COMPLETED will schedule announcements after the user unlocks.
                    if (!locked) AnnouncementWorker.schedule(context)
                } catch (_: Throwable) {
                }
                if (action != Intent.ACTION_BOOT_COMPLETED) return@Thread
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
                val config = XrayConfig.proxy(link, dns, domains, prefs.fragment, prefs.blockAds, prefs.allowLan(LanAddress.hotspotUp()), prefs.hotspotPort, LanAuth.forConfig(context, prefs.hotspotPort))
                // Read the previous selection before writeDesired replaces the saved connection.
                val allowed = VpnFiles.bootAllowedApps(context)
                VpnFiles.writeDesired(context, config, "proxy", server.name, prefs.excluded.toList(), allowed, dns)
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

    companion object {
        internal fun handlesAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED
    }
}
