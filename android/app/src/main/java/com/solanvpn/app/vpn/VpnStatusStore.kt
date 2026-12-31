package com.solanvpn.app.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.io.File

object VpnStatusStore {
    const val ACTION = "com.solanvpn.app.VPN_STATUS"

    fun write(context: Context, status: VpnStatus) {
        val stamped = status.copy(
            seq = if (status.seq > 0L) status.seq else System.currentTimeMillis(),
            at = if (status.at > 0L) status.at else System.currentTimeMillis(),
        )
        val json = stamped.toJson()
        val file = File(context.filesDir, "vpn-status.json")
        val tmp = File(context.filesDir, "vpn-status.json.tmp")
        tmp.writeText(json.toString())
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) file.writeText(json.toString())
        val broadcast = Intent(ACTION).setPackage(context.packageName)
            .putExtra("phase", stamped.phase.name)
            .putExtra("message", stamped.message)
            .putExtra("mode", stamped.mode)
            .putExtra("title", stamped.title)
            .putExtra("up", stamped.up)
            .putExtra("down", stamped.down)
            .putExtra("since", stamped.since)
            .putExtra("seq", stamped.seq)
            .putExtra("at", stamped.at)
            .putExtra("serverId", stamped.serverId)
            .putExtra("attemptId", stamped.attemptId)
        context.sendBroadcast(broadcast)
        try {
            com.solanvpn.app.widget.WidgetController.refreshAll(context)
        } catch (_: Throwable) {
        }
    }

    fun read(context: Context): VpnStatus? {
        val file = File(context.filesDir, "vpn-status.json")
        if (!file.exists()) return null
        return try {
            VpnStatus.fromJson(JSONObject(file.readText()))
        } catch (_: Throwable) {
            null
        }
    }

    fun osHasVpn(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return manager.allNetworks.any { network ->
            manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }
}
