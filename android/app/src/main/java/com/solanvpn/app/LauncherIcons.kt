package com.solanvpn.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.solanvpn.app.ui.BrandIcons

object LauncherIcons {
    fun apply(context: Context, id: String) {
        val selected = BrandIcons.of(id).id
        val pm = context.packageManager
        BrandIcons.all.forEach { icon ->
            val component = ComponentName(context.packageName, "${context.packageName}.${icon.alias}")
            val state = if (icon.id == selected) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
}
