package com.solanvpn.app.vpn

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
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
        private const val NETWORK_MIGRATION = "periodic_network_constraint_v1"

        private fun networkConstraints(): Constraints =
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun periodicRequest(): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<AnnouncementWorker>(15, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .build()

        internal fun immediateRequest(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<AnnouncementWorker>()
                .setConstraints(networkConstraints())
                .build()

        internal fun periodicPolicy(networkMigrationDone: Boolean): ExistingPeriodicWorkPolicy =
            if (networkMigrationDone) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE

        @Synchronized
        fun schedule(context: Context) {
            WorkManagerStartup.scheduleSafely {
                val app = context.applicationContext
                if (!WorkManagerStartup.isDefaultProcess(app)) return@scheduleSafely
                if (!WorkManager.isInitialized()) {
                    runCatching { WorkManager.initialize(app, WorkManagerStartup.configuration()) }
                }
                if (!WorkManager.isInitialized()) return@scheduleSafely
                val manager = WorkManager.getInstance(app)
                val settings = app.getSharedPreferences("solan-announcement-scheduler", Context.MODE_PRIVATE)
                val migrated = settings.getBoolean(NETWORK_MIGRATION, false)
                // Apply the network constraint once to jobs created by older versions.
                // UPDATE preserves the existing periodic timing; later calls keep the job.
                val periodic = manager.enqueueUniquePeriodicWork(
                    "solan-announcements",
                    periodicPolicy(migrated),
                    periodicRequest(),
                )
                if (!migrated) {
                    val result = periodic.result
                    result.addListener({
                        runCatching {
                            result.get()
                            settings.edit().putBoolean(NETWORK_MIGRATION, true).apply()
                        }
                    }, java.util.concurrent.Executor { command -> command.run() })
                }
                manager.enqueueUniqueWork(
                    "solan-announcements-now",
                    ExistingWorkPolicy.REPLACE,
                    immediateRequest(),
                )
            }
        }
    }
}
