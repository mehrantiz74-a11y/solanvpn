package com.solanvpn.app

import androidx.work.Configuration
import com.solanvpn.app.vpn.WorkManagerStartup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WorkManagerStartupTest {
    @Test
    fun solanAppProvidesWorkManagerConfiguration() {
        assertTrue(Configuration.Provider::class.java.isAssignableFrom(SolanApp::class.java))
        val method = SolanApp::class.java.methods.first { it.name == "getWorkManagerConfiguration" }
        assertTrue(Configuration::class.java.isAssignableFrom(method.returnType))
    }

    @Test
    fun safeSchedulingNeverThrows() {
        assertTrue(WorkManagerStartup.scheduleSafely { })
        assertFalse(WorkManagerStartup.scheduleSafely { error("work manager unavailable") })
        WorkManagerStartup.scheduleSafely { throw IllegalStateException("WorkManager is not initialized properly.") }
    }

    @Test
    fun releaseRulesKeepWorkManagerStartupAndAppComponents() {
        val rules = readFirst("proguard-rules.pro", "app/proguard-rules.pro")
        val manifest = readFirst("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        listOf(
            "androidx.work.**",
            "androidx.work.WorkManagerInitializer",
            "androidx.work.Configuration\$Provider",
            "androidx.startup.**",
            "androidx.startup.InitializationProvider",
            "com.solanvpn.app.SolanApp",
            "com.solanvpn.app.MainActivity",
            "com.solanvpn.app.vpn.SolanVpnService",
            "com.solanvpn.app.vpn.AnnouncementWorker",
            "com.solanvpn.app.widget.SolanVpnTileService",
            "com.solanvpn.app.widget.SolanVpnWidgetProvider",
            "libv2ray.**",
            "go.**",
            "okhttp3.**",
        ).forEach { needle ->
            assertTrue("missing keep rule $needle", rules.contains(needle))
        }
        assertTrue(manifest.contains("androidx.startup.InitializationProvider"))
        assertTrue(manifest.contains("androidx.work.WorkManagerInitializer"))
        assertFalse(manifest.contains("tools:node=\"remove\""))
    }

    private fun readFirst(vararg paths: String): String {
        val file = paths.map(::File).firstOrNull { it.isFile } ?: error("missing ${paths.joinToString()}")
        return file.readText()
    }
}
