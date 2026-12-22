package com.solanvpn.app.vpn

import android.content.Context
import com.solanvpn.app.data.SolanApi
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

object AnnouncementListener {
    private val running = AtomicBoolean(false)

    fun start(context: Context) {
        val app = context.applicationContext
        if (!running.compareAndSet(false, true)) return
        thread(name = "solan-announce-stream", isDaemon = true) {
            val api = SolanApi()
            try {
                while (running.get()) {
                    val session = AnnounceSession.load(app)
                    if (session == null) {
                        Thread.sleep(2_000L)
                        continue
                    }
                    try {
                        api.streamAnnouncements(session.first, session.second, { running.get() }) { item ->
                            AnnouncementInbox.deliver(app, item)
                        }
                    } catch (_: Throwable) {
                        Thread.sleep(2_000L)
                    }
                }
            } finally {
                running.set(false)
            }
        }
    }

    fun stop() {
        running.set(false)
    }
}
