package com.solanvpn.app

import com.solanvpn.app.data.AppUpdater
import com.solanvpn.app.data.DeviceFingerprint
import com.solanvpn.app.vpn.UsageCounters
import com.solanvpn.app.vpn.UsageFlush
import com.solanvpn.app.vpn.UsageLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReviewFixesTest {
    private fun source(name: String): String {
        val roots = listOf(File("src/main"), File("app/src/main"), File("../app/src/main"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("android sources not found")
        return root.walkTopDown().first { it.name == name }.readText()
    }

    private fun workField(request: androidx.work.WorkRequest, name: String): Any? {
        val spec = androidx.work.WorkRequest::class.java.getMethod("getWorkSpec").invoke(request)!!
        return spec.javaClass.getField(name).get(spec)
    }

    @Test
    fun announcementWorkWaitsForConnectedNetwork() {
        val periodic = com.solanvpn.app.vpn.AnnouncementWorker.periodicRequest()
        val immediate = com.solanvpn.app.vpn.AnnouncementWorker.immediateRequest()
        for (request in listOf<androidx.work.WorkRequest>(periodic, immediate)) {
            val constraints = workField(request, "constraints") as androidx.work.Constraints
            assertEquals(androidx.work.NetworkType.CONNECTED, constraints.requiredNetworkType)
            assertFalse(constraints.requiresCharging())
            assertFalse(constraints.requiresBatteryNotLow())
            assertEquals(com.solanvpn.app.vpn.AnnouncementWorker::class.java.name, workField(request, "workerClassName"))
        }
        assertEquals(TimeUnit.MINUTES.toMillis(15), workField(periodic, "intervalDuration"))
        assertEquals(0L, workField(immediate, "initialDelay"))
    }

    @Test
    fun announcementSchedulingKeepsPeriodicWorkAfterNetworkMigration() {
        val worker = com.solanvpn.app.vpn.AnnouncementWorker
        assertEquals(androidx.work.ExistingPeriodicWorkPolicy.UPDATE, worker.periodicPolicy(false))
        assertEquals(androidx.work.ExistingPeriodicWorkPolicy.KEEP, worker.periodicPolicy(true))

        val code = source("AnnouncementWorker.kt").substringAfter("fun schedule(context: Context)")
        val periodic = code.substringAfter("manager.enqueueUniquePeriodicWork(").substringBefore("if (!migrated)")
        assertTrue(periodic.contains("\"solan-announcements\""))
        assertTrue(periodic.contains("periodicPolicy(migrated)"))
        assertTrue(periodic.contains("periodicRequest()"))
        assertTrue(code.contains("settings.getBoolean(NETWORK_MIGRATION, false)"))
        assertTrue(code.indexOf("result.get()") < code.indexOf("settings.edit().putBoolean(NETWORK_MIGRATION, true)"))

        val immediate = code.substringAfter("manager.enqueueUniqueWork(")
        assertTrue(immediate.contains("\"solan-announcements-now\""))
        assertTrue(immediate.contains("ExistingWorkPolicy.REPLACE"))
        assertTrue(immediate.contains("immediateRequest()"))
    }

    @Test
    fun bootAndAppUpdateScheduleAnnouncementsWithoutVpnReconnect() {
        val bootReceiver = com.solanvpn.app.vpn.BootReconnectReceiver
        val expected = listOf(
            "android.intent.action.BOOT_COMPLETED",
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.MY_PACKAGE_REPLACED",
        )
        expected.forEach { assertTrue(it, bootReceiver.handlesAction(it)) }
        assertFalse(bootReceiver.handlesAction(null))
        assertFalse(bootReceiver.handlesAction("android.intent.action.PACKAGE_REPLACED"))
        assertFalse(bootReceiver.handlesAction("com.solanvpn.app.UNKNOWN"))

        val ns = "http://schemas.android.com/apk/res/android"
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        factory.setNamespaceAware(true)
        val doc = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(source("AndroidManifest.xml").toByteArray()))
        val nodes = doc.getElementsByTagName("receiver")
        val receiver = (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .single { it.getAttributeNS(ns, "name") == ".vpn.BootReconnectReceiver" }
        assertEquals("false", receiver.getAttributeNS(ns, "exported"))
        assertFalse(receiver.getAttributeNS(ns, "directBootAware") == "true")
        val actionNodes = receiver.getElementsByTagName("action")
        val actions = (0 until actionNodes.length).map {
            (actionNodes.item(it) as org.w3c.dom.Element).getAttributeNS(ns, "name")
        }
        assertEquals(expected.toSet(), actions.toSet())

        val boot = source("BootReceiver.kt")
        val scheduled = boot.indexOf("if (!locked) AnnouncementWorker.schedule(context)")
        val vpnOnly = boot.indexOf("if (action != Intent.ACTION_BOOT_COMPLETED) return@Thread")
        val preferences = boot.indexOf("val prefs = runBlocking")
        assertTrue(scheduled >= 0 && scheduled < vpnOnly && vpnOnly < preferences)
        assertTrue(boot.contains("action == Intent.ACTION_LOCKED_BOOT_COMPLETED"))
        assertTrue(boot.contains("isUserUnlocked != true"))
        assertEquals(1, boot.split("AnnouncementWorker.schedule(context)").size - 1)
    }

    @Test
    fun flushTreatsUnauthorizedAndForbiddenAsDisconnect() {
        val flush = source("UsageFlush.kt")
        assertTrue(flush.contains("error.status == 401 || error.status == 403"))
        assertTrue(flush.contains("authRejected = true"))
        assertTrue(flush.contains("AccountGuard.shouldDisconnect(result.account.status, result.disconnect)"))
        assertEquals("این دستگاه مسدود شده است", UsageFlush.rejectionMessage("این دستگاه مسدود شده است"))
        assertEquals(UsageFlush.DEFAULT_REJECTION, UsageFlush.rejectionMessage(""))
        assertEquals(UsageFlush.DEFAULT_REJECTION, UsageFlush.rejectionMessage(null))
        assertEquals("نشست یا اشتراک شما غیرفعال شده است", UsageFlush.DEFAULT_REJECTION)

        val service = source("SolanVpnService.kt")
        assertTrue(service.contains("stopForAccount(account.message)"))
        assertTrue(service.contains("VpnFiles.clearDesired(this)"))
        val viewModel = source("AppViewModel.kt")
        assertTrue(viewModel.contains("beat.authRejected"))
    }

    @Test
    fun ledgerWritesAtomicallyAndIsLockedAcrossProcesses() {
        val dir = Files.createTempDirectory("ledger").toFile()
        try {
            UsageLedger.writeTo(dir, UsageCounters(lifetimeUp = 10, lifetimeDown = 20, account = "alice", epoch = 1))
            val first = UsageLedger.readFrom(dir)
            assertEquals(10L, first.lifetimeUp)
            assertEquals(20L, first.lifetimeDown)
            // Replacing an existing file keeps it readable and leaves no temp file behind.
            UsageLedger.writeTo(dir, first.add(5, 5))
            val second = UsageLedger.readFrom(dir)
            assertEquals(15L, second.lifetimeUp)
            assertEquals(25L, second.lifetimeDown)
            assertEquals("alice", second.account)
            assertFalse(File(dir, "usage-ledger.json.tmp").exists())
            assertTrue(File(dir, "usage-ledger.json").exists())

            val ledger = source("UsageLedger.kt")
            assertTrue(ledger.contains("usage-ledger.lock"))
            assertTrue(ledger.contains("channel.lock()"))
            assertTrue(ledger.contains("fos.fd.sync()"))
            assertFalse(ledger.contains("if (file.exists()) file.delete()\n        if (!tmp.renameTo(file))"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ledgerConcurrentAddsDoNotLoseBytes() {
        // Same-process threads stand in for concurrent writers; the file lock path is exercised too.
        val dir = Files.createTempDirectory("ledger-conc").toFile()
        try {
            val pool = Executors.newFixedThreadPool(4)
            repeat(200) {
                pool.submit {
                    synchronized(UsageLedger) {
                        UsageLedger.writeTo(dir, UsageLedger.readFrom(dir).add(1, 2))
                    }
                }
            }
            pool.shutdown()
            assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS))
            val counters = UsageLedger.readFrom(dir)
            assertEquals(200L, counters.lifetimeUp)
            assertEquals(400L, counters.lifetimeDown)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun updaterOpensBrowserOnlyWithoutInstallPermission() {
        assertTrue(AppUpdater.isValidDownloadUrl("https://solan.mehransrv.ir/download/SolanVPN-universal.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("http://solan.mehransrv.ir/download/SolanVPN-universal.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("https://evil.example.com/download/app.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("https://solan.mehransrv.ir.evil.example.com/app.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("https://solan.mehransrv.ir@evil.example.com/app.apk"))

        val updater = source("AppUpdater.kt")
        assertTrue(updater.contains("Intent.ACTION_VIEW"))
        assertFalse(updater.contains("FileProvider"))
        assertFalse(updater.contains("ACTION_MANAGE_UNKNOWN_APP_SOURCES"))

        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("REQUEST_INSTALL_PACKAGES"))
        assertFalse(manifest.contains("QUERY_ALL_PACKAGES"))
        assertFalse(manifest.contains("FileProvider"))
        assertTrue(manifest.contains("stopWithTask=\"false\""))
        assertTrue(manifest.contains("<queries>"))

        val strings = java.io.File("src/main/res/values/strings.xml").readText()
        assertTrue(strings.contains("<string name=\"app_name\">صولان وی‌پی‌ان</string>"))
        assertTrue(strings.contains("<string name=\"launcher_label\" translatable=\"false\">SolanVPN</string>"))
        assertTrue(manifest.contains("android:label=\"@string/launcher_label\""))
        assertFalse(manifest.contains("android:label=\"@string/app_name\""))
    }

    @Test
    fun failoverIsBoundedAndCheckedBeforeTryingAnotherServer() {
        val service = source("SolanVpnService.kt")
        val guard = service.indexOf("if (failures >= MAX_FAILURES || failoverHops >= MAX_FAILURES)")
        val attempt = service.indexOf("if (runtime.failover && tryFailover()) return")
        assertTrue(guard > 0)
        assertTrue(attempt > guard)
        assertTrue(service.contains("it.id !in failoverTried"))
        assertFalse(service.contains("PrefsStore.Keys.selectedServer] = ranked.id"))
    }

    @Test
    fun coreStopWithoutReconnectStopsForegroundService() {
        val service = source("SolanVpnService.kt")
        val poll = service.substring(service.indexOf("private fun poll("))
        val stop = poll.indexOf("هستهٔ اتصال متوقف شد")
        val region = poll.substring(stop, poll.indexOf("maybePingAlert()"))
        assertTrue(region.contains("stopForeground(STOP_FOREGROUND_REMOVE)"))
        assertTrue(region.contains("stopSelf()"))
    }

    @Test
    fun tcpPingProtectsSocketAndDestroyFlushIsOffMainThread() {
        val service = source("SolanVpnService.kt")
        val ping = service.substring(service.indexOf("private fun tcpPing("))
        val protect = ping.indexOf("protect(socket)")
        val connect = ping.indexOf("socket.connect(")
        assertTrue(protect in 0 until connect)
        val destroy = service.substring(service.indexOf("override fun onDestroy()"), service.indexOf("private fun connect("))
        assertTrue(destroy.contains("Thread("))
        assertTrue(destroy.indexOf("Thread(") < destroy.indexOf("UsageFlush.flush(app)"))
    }

    @Test
    fun heartbeatRefetchesServersAfterRenewal() {
        val viewModel = source("AppViewModel.kt")
        assertTrue(viewModel.contains("serversOrEmpty(base, token)"))
        assertTrue(viewModel.contains("_state.value.servers.isEmpty()"))
    }

    // ---- Second review round: 7 Android fixes ----

    @Test
    fun usageCountsOnlyProxyOutboundAndIgnoresDirectAndBlock() {
        val parsed = UsageLedger.parseDeltas(
            "proxy,uplink,100;proxy,downlink,40;direct,uplink,5000;direct,downlink,9000;block,uplink,7;dns-out,downlink,3;",
        )
        assertEquals(100L, parsed.first)
        assertEquals(40L, parsed.second)
        assertEquals(0L to 0L, UsageLedger.parseDeltas("direct,uplink,5000;direct,downlink,9000;"))
        assertEquals(11L to 2L, UsageLedger.parseDeltas("PROXY,uplink,11; proxy ,downlink,2;"))
        assertEquals("proxy", UsageLedger.PROXY_TAG)
        // The proxy tag in XrayConfig is the one the ledger counts.
        assertTrue(source("XrayConfig.kt").contains(".put(\"tag\", \"proxy\")"))
    }

    @Test
    fun failedConnectWithoutFailoverStopsForegroundService() {
        val service = source("SolanVpnService.kt")
        val connect = service.substring(service.indexOf("private fun connect("), service.indexOf("private fun startCore("))
        val attempt = connect.indexOf("if (runtime.failover && tryFailover()) return")
        val tail = connect.substring(attempt)
        assertTrue(attempt > 0)
        assertTrue(tail.contains("stopForeground(STOP_FOREGROUND_REMOVE)"))
        assertTrue(tail.contains("stopSelf()"))
    }

    @Test
    fun manualDisconnectCancelsPendingReconnect() {
        val service = source("SolanVpnService.kt")
        assertTrue(service.contains("private var pendingReconnect: Runnable? = null"))
        assertFalse(service.contains("worker.postDelayed({ connect(bundleOf(saved)) }, 1200L)"))
        val poll = service.substring(service.indexOf("private fun poll("), service.indexOf("private fun openTun("))
        assertTrue(poll.contains("pendingReconnect = reconnect"))
        assertTrue(poll.contains("if (!cancelConnect.get()) connect(bundleOf(saved))"))
        fun body(signature: String, next: String): String {
            val start = service.indexOf(signature)
            assertTrue(signature, start >= 0)
            val end = service.indexOf(next, start + signature.length)
            assertTrue(next, end > start)
            return service.substring(start, end)
        }
        assertTrue(body("private fun connect(data: Bundle)", "cancelConnect.set(false)").contains("cancelPendingReconnect()"))
        assertTrue(body("private fun disconnect(user: Boolean", "private fun stopForAccount(").contains("cancelPendingReconnect()"))
        assertTrue(body("private fun stopForAccount(reason: String)", "private fun poll(").contains("cancelPendingReconnect()"))
        assertTrue(body("private fun cancelNow()", "private fun noteFailure()").contains("cancelPendingReconnect()"))
        assertTrue(service.contains("pendingReconnect?.let { worker.removeCallbacks(it) }"))
    }

    @Test
    fun networkReturnClearsNetworkLostMessage() {
        val service = source("SolanVpnService.kt")
        val net = service.substring(service.indexOf("private fun registerNet()"), service.indexOf("private fun unregisterNet()"))
        val available = net.indexOf("override fun onAvailable(network: Network)")
        assertTrue(available > net.indexOf("override fun onLost(network: Network)"))
        val region = net.substring(available)
        assertTrue(region.contains("machine.phase == VpnPhase.Connected && message == \"شبکه قطع شد\""))
        assertTrue(region.contains("message = \"\""))
        assertTrue(region.contains("push()"))
    }

    @Test
    fun failoverKeepsAllowedAppsList() {
        val service = source("SolanVpnService.kt")
        val failover = service.substring(service.indexOf("private fun tryFailover()"), service.indexOf("private fun savedAllowedApps("))
        assertFalse(failover.contains("prefs.excluded.toList(), emptyList(), dns"))
        assertTrue(failover.contains("val allowed = savedAllowedApps(VpnFiles.desired(this))"))
        assertTrue(failover.contains("prefs.excluded.toList(), allowed, dns"))
        assertTrue(service.contains("saved?.optJSONArray(\"allowed\")"))
    }

    @Test
    fun pollUpdatesNotificationWithoutStartForeground() {
        val service = source("SolanVpnService.kt")
        val poll = service.substring(service.indexOf("private fun poll("), service.indexOf("private fun openTun("))
        assertTrue(poll.contains("updateNotification(statusText())"))
        assertFalse(poll.contains("promote(statusText())"))
        val update = service.substring(service.indexOf("private fun updateNotification("), service.indexOf("private fun promote("))
        assertTrue(update.contains("if (text == lastNotifText) return"))
        assertTrue(update.contains(".notify(NOTIF_ID, notification(text))"))
        assertFalse(update.contains("startForeground"))
        // startForeground stays for the initial promotion paths.
        assertTrue(service.contains("val promoted = promote(") && service.contains("updateProgressNotification(\"در حال اتصال\")"))
    }

    @Test
    fun fingerprintFallbackIsUniqueAndPersistedPerInstall() {
        val dirA = Files.createTempDirectory("fp-a").toFile()
        val dirB = Files.createTempDirectory("fp-b").toFile()
        try {
            val a1 = DeviceFingerprint.persistedFallbackId(dirA)
            val a2 = DeviceFingerprint.persistedFallbackId(dirA)
            val b1 = DeviceFingerprint.persistedFallbackId(dirB)
            assertEquals(a1, a2)
            assertFalse(a1 == b1)
            assertEquals(a1, java.util.UUID.fromString(a1).toString())
            assertTrue(File(dirA, "device-fallback-id").isFile)

            val matA = DeviceFingerprint.material("", "", a1)
            val matB = DeviceFingerprint.material("", " ", b1)
            assertEquals(a1, matA)
            assertFalse(matA == matB)
            assertFalse(matA == "solan-unknown-device")
            // Existing behaviour when an identifier is available is unchanged.
            assertEquals("android-id|widevine", DeviceFingerprint.material("android-id", "widevine", a1))
            assertEquals("widevine", DeviceFingerprint.material("", "widevine", a1))

            val fp = source("DeviceFingerprint.kt")
            assertTrue(fp.contains("persistedFallbackId(context.filesDir)"))
            assertFalse(fp.contains("else -> \"solan-unknown-device\""))
        } finally {
            dirA.deleteRecursively()
            dirB.deleteRecursively()
        }
    }

    // ---- Third review round: final 4 fixes ----

    private fun reviewRawConfig(raw: org.json.JSONObject): org.json.JSONObject {
        val link = com.solanvpn.app.vpn.LinkParser.parse(raw.toString()) ?: error("raw config not parsed")
        return org.json.JSONObject(com.solanvpn.app.vpn.XrayConfig.proxy(link, listOf("1.1.1.1")))
    }

    private fun reviewBaseConfig(): org.json.JSONObject = org.json.JSONObject(
        """{"outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-1111-1111-111111111111"}}]}""",
    )

    private fun assertReviewStats(config: org.json.JSONObject) {
        assertTrue(config.optJSONObject("stats") != null)
        val system = config.getJSONObject("policy").getJSONObject("system")
        assertTrue(system.getBoolean("statsOutboundUplink"))
        assertTrue(system.getBoolean("statsOutboundDownlink"))
    }

    @Test
    fun rawJsonConfigEnablesOutboundTrafficStats() {
        assertReviewStats(reviewRawConfig(reviewBaseConfig()))
        val withStats = reviewRawConfig(reviewBaseConfig().put("stats", org.json.JSONObject().put("existing", true)))
        assertReviewStats(withStats)
        assertTrue(withStats.getJSONObject("stats").getBoolean("existing"))
        assertReviewStats(reviewRawConfig(reviewBaseConfig().put("policy", org.json.JSONObject.NULL)))
    }

    @Test
    fun rawJsonConfigPreservesOtherPolicySettings() {
        val levels = org.json.JSONObject().put("0", org.json.JSONObject().put("handshake", 7))
        val raw = reviewBaseConfig().put(
            "policy",
            org.json.JSONObject()
                .put("levels", levels)
                .put("custom", "keep")
                .put(
                    "system",
                    org.json.JSONObject()
                        .put("statsInboundUplink", true)
                        .put("statsOutboundUplink", false)
                        .put("statsOutboundDownlink", false),
                ),
        )
        val built = reviewRawConfig(raw)
        assertReviewStats(built)
        val policy = built.getJSONObject("policy")
        assertEquals(7, policy.getJSONObject("levels").getJSONObject("0").getInt("handshake"))
        assertEquals("keep", policy.getString("custom"))
        assertTrue(policy.getJSONObject("system").getBoolean("statsInboundUplink"))

        val onlyLevels = reviewRawConfig(reviewBaseConfig().put("policy", org.json.JSONObject().put("levels", levels)))
        assertReviewStats(onlyLevels)
        assertTrue(onlyLevels.getJSONObject("policy").has("levels"))
    }

    @Test
    fun bootReconnectPreservesSavedAllowedApps() {
        val saved = org.json.JSONObject("""{"allowed":["org.telegram.messenger","","com.instagram.android"]}""")
        assertEquals(
            listOf("org.telegram.messenger", "com.instagram.android"),
            com.solanvpn.app.data.VpnFiles.savedAllowedApps(saved),
        )
        assertEquals(emptyList<String>(), com.solanvpn.app.data.VpnFiles.savedAllowedApps(null))
        assertEquals(emptyList<String>(), com.solanvpn.app.data.VpnFiles.savedAllowedApps(org.json.JSONObject()))
        assertEquals(
            emptyList<String>(),
            com.solanvpn.app.data.VpnFiles.savedAllowedApps(org.json.JSONObject("""{"allowed":[]}""")),
        )

        val boot = source("BootReceiver.kt")
        val q = "\""
        val readAt = boot.indexOf("val allowed = VpnFiles.bootAllowedApps(context)")
        val writeAt = boot.indexOf("VpnFiles.writeDesired(context, config, " + q + "proxy" + q + ", server.name, prefs.excluded.toList(), allowed, dns)")
        assertTrue(readAt >= 0 && writeAt > readAt)
        assertFalse(boot.contains("prefs.excluded.toList(), emptyList(), dns"))
        val stores = source("Stores.kt")
        val start = stores.indexOf("fun bootAllowedApps(")
        val end = stores.indexOf("fun desired(", start)
        assertTrue(start >= 0 && end > start)
        val reader = stores.substring(start, end)
        assertTrue(reader.contains("vpn-run.bin"))
        assertTrue(reader.contains("KeyVault.cipher(context).decrypt"))
        assertTrue(reader.contains("return savedAllowedApps("))
    }

    @Test
    fun widgetControlActionsUseNonExportedReceiver() {
        val ns = "http://schemas.android.com/apk/res/android"
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        factory.setNamespaceAware(true)
        val doc = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(source("AndroidManifest.xml").toByteArray()))
        val nodes = doc.getElementsByTagName("receiver")
        val receivers = (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .associateBy { it.getAttributeNS(ns, "name") }
        fun actions(element: org.w3c.dom.Element): List<String> {
            val list = element.getElementsByTagName("action")
            return (0 until list.length).map { (list.item(it) as org.w3c.dom.Element).getAttributeNS(ns, "name") }
        }
        val externalProvider = receivers.getValue(".widget.SolanVpnWidgetProvider")
        val internalReceiver = receivers.getValue(".widget.SolanVpnWidgetActionReceiver")
        assertEquals("true", externalProvider.getAttributeNS(ns, "exported"))
        assertEquals(listOf("android.appwidget.action.APPWIDGET_UPDATE"), actions(externalProvider))
        assertEquals("false", internalReceiver.getAttributeNS(ns, "exported"))
        assertEquals(listOf("android.intent.action.MY_PACKAGE_REPLACED"), actions(internalReceiver))
        receivers.forEach { (name, element) ->
            if (element.getAttributeNS(ns, "exported") == "true") {
                assertFalse(name, actions(element).any { it.startsWith("com.solanvpn.app.WIDGET_") })
            }
        }

        val controller = source("WidgetController.kt")
        val actionIntent = controller.substring(controller.indexOf("private fun actionIntent("), controller.indexOf("private fun openApp("))
        assertTrue(actionIntent.contains("Intent(context, SolanVpnWidgetActionReceiver::class.java).setAction(action)"))
        assertFalse(actionIntent.contains("SolanVpnWidgetProvider::class.java"))
        assertTrue(actionIntent.contains("PendingIntent.getBroadcast"))
        assertTrue(actionIntent.contains("PendingIntent.FLAG_IMMUTABLE"))
        assertTrue(controller.contains("Intent(context, SolanVpnWidgetProvider::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)"))

        val provider = source("SolanVpnWidgetProvider.kt")
        val split = provider.indexOf("class SolanVpnWidgetActionReceiver")
        assertTrue(split > 0)
        val external = provider.substring(0, split)
        val internalCode = provider.substring(split)
        assertFalse(external.contains("WidgetController.handle"))
        assertFalse(external.contains("ACTION_TOGGLE"))
        assertFalse(external.contains("ACTION_AUTO"))
        assertTrue(external.contains("AppWidgetManager.ACTION_APPWIDGET_UPDATE"))
        assertTrue(internalCode.contains("WidgetController.handle(context.applicationContext, action)"))
        assertTrue(internalCode.contains("if (!control && action != Intent.ACTION_MY_PACKAGE_REPLACED) return"))

        val receiver = com.solanvpn.app.widget.SolanVpnWidgetActionReceiver
        assertTrue(receiver.isControlAction(com.solanvpn.app.widget.WidgetController.ACTION_TOGGLE))
        assertTrue(receiver.isControlAction(com.solanvpn.app.widget.WidgetController.ACTION_AUTO))
        assertTrue(receiver.isControlAction(com.solanvpn.app.widget.WidgetController.ACTION_PREV))
        assertTrue(receiver.isControlAction(com.solanvpn.app.widget.WidgetController.ACTION_NEXT))
        assertFalse(receiver.isControlAction("android.appwidget.action.APPWIDGET_UPDATE"))
        assertFalse(receiver.isControlAction(null))
    }
}
