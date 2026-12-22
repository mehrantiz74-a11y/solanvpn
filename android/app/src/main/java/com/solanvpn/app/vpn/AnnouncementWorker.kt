package com.solanvpn.app.vpn

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.solanvpn.app.data.PrefsStore
import com.solanvpn.app.data.SolanApi
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class AnnouncementWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = PrefsStore(applicationContext).flow.first()
        if (prefs.apiBase.isBlank() || prefs.token.isBlank()) return Result.success()
        return try {
            val (_, items) = SolanApi().news(prefs.apiBase, prefs.token, prefs.lastNotified)
            val primedFile = java.io.File(applicationContext.filesDir, "announcements-delivered.txt")
            val alreadyPrimed = primedFile.exists() && primedFile.readText().contains("primed")
            if (!alreadyPrimed) {
                DeliveredAnnouncements.prime(applicationContext, items.map { it.id })
            } else {
                items.sortedBy { it.id }.forEach { AnnouncementInbox.deliver(applicationContext, it) }
            }
            val newest = items.maxOfOrNull { it.id } ?: prefs.lastNotified
            if (newest > prefs.lastNotified) {
                PrefsStore(applicationContext).update { it[PrefsStore.Keys.lastNotified] = newest }
            }
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManagerStartup.scheduleSafely {
                val app = context.applicationContext
                if (!WorkManagerStartup.isDefaultProcess(app)) return@scheduleSafely
                if (!WorkManager.isInitialized()) {
                    runCatching { WorkManager.initialize(app, WorkManagerStartup.configuration()) }
                }
                if (!WorkManager.isInitialized()) return@scheduleSafely
                val manager = WorkManager.getInstance(app)
                manager.enqueueUniquePeriodicWork(
                    "solan-announcements",
                    ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<AnnouncementWorker>(15, TimeUnit.MINUTES).build(),
                )
                manager.enqueueUniqueWork(
                    "solan-announcements-now",
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<AnnouncementWorker>().build(),
                )
            }
        }
    }
}
