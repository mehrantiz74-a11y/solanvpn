package com.solanvpn.app

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import com.solanvpn.app.vpn.AnnouncementListener
import com.solanvpn.app.vpn.AnnouncementNotifier
import com.solanvpn.app.vpn.AnnouncementWorker
import com.solanvpn.app.vpn.PushRegistration
import com.solanvpn.app.vpn.WorkManagerStartup

class SolanApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = WorkManagerStartup.configuration()

    override fun onCreate() {
        super.onCreate()
        runCatching { CrashGuard.install(this) }
        runCatching { AnnouncementNotifier.ensureChannel(this) }
        if (!WorkManagerStartup.isDefaultProcess(this)) return
        if (!runCatching { WorkManager.isInitialized() }.getOrDefault(false)) {
            runCatching { WorkManager.initialize(this, workManagerConfiguration) }
        }
        runCatching { AnnouncementWorker.schedule(this) }
        runCatching { AnnouncementListener.start(this) }
        runCatching { PushRegistration.start(this) }
    }
}
