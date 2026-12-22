package com.solanvpn.app.vpn

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.work.Configuration
import androidx.work.WorkManager

object WorkManagerStartup {
    fun configuration(): Configuration = Configuration.Builder().build()

    fun ensureInitialized(context: Context, configuration: Configuration = configuration()): Boolean {
        return try {
            if (!WorkManager.isInitialized()) {
                WorkManager.initialize(context.applicationContext, configuration)
            }
            WorkManager.isInitialized()
        } catch (_: Throwable) {
            runCatching { WorkManager.isInitialized() }.getOrDefault(false)
        }
    }

    fun scheduleSafely(block: () -> Unit): Boolean {
        return try {
            block()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isDefaultProcess(context: Context): Boolean {
        return runCatching {
            val current = processName(context)
            val expected = context.applicationInfo.processName?.takeIf { it.isNotBlank() } ?: context.packageName
            current.isBlank() || current == expected || current == context.packageName
        }.getOrDefault(true)
    }

    private fun processName(context: Context): String {
        if (Build.VERSION.SDK_INT >= 28) {
            return Application.getProcessName().orEmpty()
        }
        val pid = Process.myPid()
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return ""
        return manager.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName.orEmpty()
    }
}
