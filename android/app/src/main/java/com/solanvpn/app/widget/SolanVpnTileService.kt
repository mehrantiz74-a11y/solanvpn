package com.solanvpn.app.widget

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.solanvpn.app.MainActivity
import com.solanvpn.app.R
import com.solanvpn.app.vpn.VpnPhase

class SolanVpnTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        val snap = WidgetController.snapshot(this)
        if (snap.phase != VpnPhase.Connected && snap.phase != VpnPhase.Connecting && android.net.VpnService.prepare(this) != null) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(WidgetController.EXTRA_WIDGET, "connect")
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 71, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }
        Thread({
            WidgetController.toggle(applicationContext)
            WidgetController.refreshAll(applicationContext)
        }, "solan-tile").start()
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val snap = WidgetController.snapshot(this)
        tile.label = "صولان وی‌پی‌ان"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_shield)
        tile.state = when (snap.phase) {
            VpnPhase.Connected -> Tile.STATE_ACTIVE
            VpnPhase.Connecting, VpnPhase.Disconnecting -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = snap.status
        tile.updateTile()
    }
}
