package com.solanvpn.app

import android.content.Context
import com.solanvpn.app.data.DiagnosticStore
import com.solanvpn.app.data.LogSanitizer
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

object CrashGuard {
    private val handling = AtomicBoolean(false)

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (handling.compareAndSet(false, true)) {
                runCatching {
                    val trace = StringWriter()
                    error.printStackTrace(PrintWriter(trace))
                    val version = runCatching {
                        app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    }.getOrNull().orEmpty().ifBlank { BuildConfig.VERSION_NAME }
                    DiagnosticStore(app).record(
                        type = "crash",
                        summary = LogSanitizer.sanitize("${error.javaClass.simpleName}: ${error.message.orEmpty()}", 240),
                        logs = LogSanitizer.sanitize(trace.toString(), 12000),
                        deviceModel = DiagnosticStore.deviceModel(),
                        androidVersion = DiagnosticStore.androidVersion(),
                        appVersion = version,
                    )
                }
            }
            runCatching { previous?.uncaughtException(thread, error) }
        }
    }
}
