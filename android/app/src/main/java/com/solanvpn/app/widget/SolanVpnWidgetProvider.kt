package com.solanvpn.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.solanvpn.app.R

/** Exported only for Android's standard app widget lifecycle; control actions are ignored here. */
class SolanVpnWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_solan)
            WidgetController.bind(context, views, id)
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE,
            AppWidgetManager.ACTION_APPWIDGET_DELETED,
            AppWidgetManager.ACTION_APPWIDGET_ENABLED,
            AppWidgetManager.ACTION_APPWIDGET_DISABLED,
            AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED,
            AppWidgetManager.ACTION_APPWIDGET_RESTORED -> super.onReceive(context, intent)
        }
    }
}

/** Non-exported receiver for the widget buttons, reached through this app's explicit PendingIntents. */
class SolanVpnWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val control = isControlAction(action)
        if (!control && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        Thread({
            try {
                if (control) {
                    WidgetController.handle(context.applicationContext, action)
                } else {
                    // Rebuild buttons of widgets created by an older version of the app.
                    WidgetController.refreshAll(context.applicationContext)
                }
            } finally {
                pending.finish()
            }
        }, "solan-widget").start()
    }

    companion object {
        fun isControlAction(action: String?): Boolean =
            action == WidgetController.ACTION_TOGGLE ||
                action == WidgetController.ACTION_PREV ||
                action == WidgetController.ACTION_NEXT ||
                action == WidgetController.ACTION_AUTO
    }
}
