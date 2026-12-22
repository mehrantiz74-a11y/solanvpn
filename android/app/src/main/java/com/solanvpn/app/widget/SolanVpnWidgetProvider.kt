package com.solanvpn.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.solanvpn.app.R

class SolanVpnWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_solan)
            WidgetController.bind(context, views, id)
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        if (action == WidgetController.ACTION_TOGGLE || action == WidgetController.ACTION_PREV || action == WidgetController.ACTION_NEXT || action == WidgetController.ACTION_AUTO) {
            val pending = goAsync()
            Thread({
                try {
                    WidgetController.handle(context.applicationContext, action)
                } finally {
                    pending.finish()
                }
            }, "solan-widget").start()
            return
        }
        super.onReceive(context, intent)
    }
}
