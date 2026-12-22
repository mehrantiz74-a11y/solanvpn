package com.solanvpn.app

import com.solanvpn.app.security.AesGcmCipher
import com.solanvpn.app.util.formatDuration
import com.solanvpn.app.data.ServerNode
import com.solanvpn.app.util.bestRespondingServer
import com.solanvpn.app.util.fastestConfig
import com.solanvpn.app.util.groupServersByCountry
import com.solanvpn.app.util.sortServersByPing
import com.solanvpn.app.util.normalizeSupportUrl
import com.solanvpn.app.util.persianCountryName
import com.solanvpn.app.util.pingSignal
import com.solanvpn.app.util.sortCountryGroups
import com.solanvpn.app.data.DeviceFingerprint
import com.solanvpn.app.data.LogSanitizer
import com.solanvpn.app.util.deviceCapacityLabel
import com.solanvpn.app.util.formatJalaliLong
import com.solanvpn.app.util.remainingFill
import com.solanvpn.app.util.timeFill
import com.solanvpn.app.util.usageSnapshot
import com.solanvpn.app.util.volumeTone
import com.solanvpn.app.util.gregorianToJalali
import com.solanvpn.app.util.maskIp
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.PingTester
import com.solanvpn.app.vpn.VpnPhase
import com.solanvpn.app.vpn.VpnStateMachine
import com.solanvpn.app.vpn.XrayConfig
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    @Test
    fun jalaliKnownDates() {
        assertEquals(Triple(1404, 1, 1), gregorianToJalali(2025, 3, 21))
        assertEquals(Triple(1404, 4, 19), gregorianToJalali(2025, 7, 10))
        assertEquals(Triple(1405, 9, 30), gregorianToJalali(2026, 12, 21))
    }

    @Test
    fun parsesVlessRealityAndXhttp() {
        val reality = LinkParser.parse(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?encryption=none&security=reality&sni=www.example.com&fp=chrome&pbk=PUBLIC&sid=abcd&type=tcp&flow=xtls-rprx-vision#FI-1",
        )
        assertNotNull(reality)
        assertEquals("vless", reality!!.protocol)
        assertEquals("example.com", reality.host)
        assertEquals(443, reality.port)
        assertEquals("reality", reality.security)
        assertEquals("PUBLIC", reality.publicKey)
        assertEquals("FI-1", reality.name)

        val xhttp = LinkParser.parse(
            "vless://11111111-1111-1111-1111-111111111111@example.com:443?type=splithttp&security=tls&path=%2Fsplit&host=cdn.example.com&mode=auto#X",
        )
        assertEquals("xhttp", xhttp!!.network)
        assertEquals("/split", xhttp.path)
    }

    @Test
    fun parsesVmessTrojanAndShadowsocks() {
        val vmessJson = """{"v":"2","ps":"vm","add":"example.com","port":"443","id":"11111111-1111-1111-1111-111111111111","aid":"0","net":"ws","type":"none","host":"example.com","path":"/ws","tls":"tls"}"""
        val encoded = java.util.Base64.getEncoder().encodeToString(vmessJson.toByteArray())
        val vmess = LinkParser.parse("vmess://$encoded")
        assertEquals("vmess", vmess!!.protocol)
        assertEquals("ws", vmess.network)

        val trojan = LinkParser.parse("trojan://secret@example.com:443?security=tls&sni=example.com#TR")
        assertEquals("trojan", trojan!!.protocol)
        assertEquals("secret", trojan.user)

        val ss = LinkParser.parse("ss://YWVzLTI1Ni1nY206cGFzcw==@example.com:8388#SS")
        assertEquals("shadowsocks", ss!!.protocol)
        assertEquals("aes-256-gcm", ss.method)
        assertEquals("pass", ss.user)
    }

    @Test
    fun xrayConfigContainsTunAndRouting() {
        val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp&flow=xtls-rprx-vision")!!
        val json = XrayConfig.proxy(link, listOf("1.1.1.1"))
        assertTrue(json.contains("\"protocol\":\"tun\""))
        assertTrue(json.contains("reality"))
        assertTrue(json.contains("dns-out"))
        assertTrue(json.contains("10.0.0.0/8"))
        val dns = XrayConfig.dnsOnly(listOf("9.9.9.9"))
        assertTrue(dns.contains("freedom"))
        assertTrue(dns.contains("9.9.9.9"))
    }

    @Test
    fun stateMachineRejectsDoubleConnect() {
        val machine = VpnStateMachine()
        assertTrue(machine.requestConnect())
        assertFalse(machine.requestConnect())
        assertTrue(machine.markConnected())
        assertEquals(VpnPhase.Connected, machine.phase)
        assertTrue(machine.requestReload())
        assertEquals(VpnPhase.Connecting, machine.phase)
        assertTrue(machine.markConnected())
        assertTrue(machine.requestDisconnect())
        assertFalse(machine.requestReload())
        machine.markDisconnected()
        assertEquals(VpnPhase.Disconnected, machine.phase)
    }

    @Test
    fun cipherRoundTripAndFormat() {
        val cipher = AesGcmCipher.fromRaw(AesGcmCipher.randomKey())
        val plain = "صولان".toByteArray()
        assertTrue(plain.contentEquals(cipher.decrypt(cipher.encrypt(plain))))
        assertEquals("۰۰:۰۱:۰۵", formatDuration(65_000))
        assertEquals("89.**.**.147", maskIp("89.1.2.147"))
    }

    @Test
    fun usageUsesRealBytesAndElapsedTime() {
        val snap = usageSnapshot(
            limitBytes = 10L * 1024 * 1024 * 1024,
            usedBytes = 8L * 1024 * 1024 * 1024,
            liveExtraBytes = 512L * 1024 * 1024,
            remainingDays = 12,
            createdAtMillis = 0L + 1_000L,
            expiresAtMillis = 1_000L + 100_000L,
            nowMillis = 1_000L + 40_000L,
            updatedAtMillis = 5_000L,
        )
        assertEquals(85, snap.usedPercent)
        assertEquals("warning", volumeTone(snap.usedPercent))
        assertEquals(40, snap.elapsedPercent)
        assertFalse(snap.exhausted)
        val full = usageSnapshot(1000, 960, 0, 1, 1, 101, 50, 1)
        assertTrue(full.exhausted)
        assertEquals("exhausted", volumeTone(full.usedPercent))
    }

    @Test
    fun disconnectingIsARealPhase() {
        val machine = VpnStateMachine(VpnPhase.Connected)
        assertTrue(machine.requestDisconnect())
        assertEquals(VpnPhase.Disconnecting, machine.phase)
        machine.markDisconnected()
        assertEquals(VpnPhase.Disconnected, machine.phase)
    }

    @Test
    fun supportLinksNormalizeBareHandles() {
        assertEquals("https://t.me/solan", normalizeSupportUrl("@solan", "telegram"))
        assertEquals("https://wa.me/98912", normalizeSupportUrl("98912", "whatsapp"))
        assertEquals("https://instagram.com/solan", normalizeSupportUrl("instagram.com/solan", "instagram"))
        assertEquals("https://t.me/solan", normalizeSupportUrl("https://t.me/solan", "telegram"))
        assertEquals("", normalizeSupportUrl("  ", "telegram"))
    }

    @Test
    fun serversGroupByCountryAndUseRealPing() {
        val nodes = listOf(
            node(1, "DE", "Germany", "de1.example", "vless"),
            node(2, "DE", "آلمان", "de2.example", "trojan"),
            node(3, "US", "US", "us1.example", "vmess"),
        )
        val groups = sortCountryGroups(groupServersByCountry(nodes, mapOf(1L to 80, 2L to 42, 3L to -1)), "ping")
        assertEquals("آلمان", groups.first().name)
        assertEquals(42, groups.first().bestPing)
        assertEquals(2, groups.first().configs.size)
        assertEquals(listOf(2L, 1L), groups.first().configs.map { it.id })
        assertEquals("US", groups.last().code)
        val ordered = sortServersByPing(nodes, mapOf(1L to 80, 2L to -1))
        assertEquals(listOf(1L, 2L, 3L), ordered.map { it.id })
        assertEquals(2L, bestRespondingServer(nodes, mapOf(1L to 80, 2L to 42, 3L to -1))!!.id)
        assertEquals(null, bestRespondingServer(nodes, mapOf(1L to -1, 2L to -1, 3L to -1)))
        assertEquals(2, groups.first().serverCount)
        assertEquals("انگلیس", persianCountryName("GB"))
        assertEquals("آمریکا", persianCountryName("US", "US"))
        val untested = groupServersByCountry(nodes, emptyMap()).first { it.code == "DE" }
        assertEquals(null, untested.bestPing)
        assertEquals(false, untested.pingMeasured)
        assertEquals(null, fastestConfig(untested, emptyMap()))
        assertEquals(null, fastestConfig(groups.first { it.code == "US" }, mapOf(3L to -1)))
        assertEquals(2L, fastestConfig(groups.first(), mapOf(1L to 80, 2L to 42))!!.id)
        assertEquals("", pingSignal(null, false))
        assertEquals("▂▄▆", pingSignal(42, true))
        assertEquals("▂", pingSignal(220, true))
    }

    @Test
    fun pingTesterMeasuresRealTcpLatency() = runBlocking {
        val server = ServerSocket(0)
        val acceptor = thread(start = true) {
            runCatching { server.accept().close() }
        }
        val hit = PingTester(timeoutMs = 1500, concurrency = 1).ping("127.0.0.1", server.localPort)
        acceptor.join(2000)
        server.close()
        assertTrue(hit.ok)
        assertTrue(hit.ms >= 0)
        val missed = PingTester(timeoutMs = 300, concurrency = 1).ping("127.0.0.1", 1)
        assertEquals(-1, missed.ms)
        assertFalse(missed.ok)
    }

    @Test
    fun sanctionedRoutingUsesOnlyListedDomains() {
        val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp")!!
        val json = XrayConfig.proxy(link, listOf("9.9.9.9"), listOf("google.com"))
        assertTrue(json.contains("domain:google.com"))
        assertTrue(json.contains("\"outboundTag\":\"direct\""))
        assertTrue(json.contains("9.9.9.9"))
    }

    @Test
    fun subscriptionGaugesAndDeviceLabelsUseRealRatios() {
        assertEquals(0.25f, remainingFill(250, 1000), 0.001f)
        assertEquals(1f, remainingFill(null, null), 0.001f)
        assertEquals(0.5f, timeFill(50, 1_000L, 101_000L), 0.02f)
        assertEquals("تا ۲۱ آذر ۱۴۰۵", formatJalaliLong(2026, 12, 12))
        assertEquals("۱ از ۱ دستگاه · تک‌کاربره", deviceCapacityLabel(1, 1))
        assertEquals("۲ از ۳ دستگاه · چندکاربره", deviceCapacityLabel(2, 3))
    }

    @Test
    fun fingerprintAndLogSanitizerStayStable() {
        assertEquals("android-id|widevine", DeviceFingerprint.material("android-id", "widevine"))
        assertEquals("android-id", DeviceFingerprint.material("android-id", ""))
        assertEquals(DeviceFingerprint.sha256Hex("same"), DeviceFingerprint.sha256Hex("same"))
        assertEquals(64, DeviceFingerprint.sha256Hex("same").length)
        val cleaned = LogSanitizer.sanitize("token=secret vless://abc@host uuid 8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f Bearer abc.def")
        assertFalse(cleaned.contains("secret"))
        assertFalse(cleaned.contains("vless://"))
        assertFalse(cleaned.contains("8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f"))
    }

    private fun node(id: Long, code: String, country: String, host: String, protocol: String) = ServerNode(
        id, host, code, country, "", false, false, true, "vless://x", host, 443, "", protocol,
    )
}
