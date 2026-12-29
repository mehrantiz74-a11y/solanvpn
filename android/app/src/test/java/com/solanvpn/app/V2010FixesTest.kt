package com.solanvpn.app

import com.solanvpn.app.data.AppUpdateInfo
import com.solanvpn.app.data.AppUpdater
import com.solanvpn.app.data.ErrorReportPolicy
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.VpnConnectPolicy
import com.solanvpn.app.vpn.XrayConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class V2010FixesTest {
    private fun b64(text: String): String =
        Base64.getEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    @Test
    fun shadowsocksParses3xuiQueryAndTrailingSlash() {
        val creds = b64("aes-256-gcm:MySecretPass123")
        val link = LinkParser.parse("ss://$creds@ss.example.com:8448?type=tcp#Iran-SS")
        assertNotNull(link)
        assertEquals("shadowsocks", link!!.protocol)
        assertEquals("ss.example.com", link.host)
        assertEquals(8448, link.port)
        assertEquals("aes-256-gcm", link.method)
        assertEquals("MySecretPass123", link.user)
        assertEquals("tcp", link.network)
        assertNull(link.security)
        assertEquals("Iran-SS", link.name)

        val withSlash = LinkParser.parse("ss://$creds@ss.example.com:8448/?type=tcp#SlashNode")
        assertNotNull(withSlash)
        assertEquals(8448, withSlash!!.port)
        assertEquals("tcp", withSlash.network)
    }

    @Test
    fun shadowsocksParsesWsTlsQueryParams() {
        val creds = b64("chacha20-ietf-poly1305:PassWord99")
        val uri = "ss://$creds@edge.example.com:443?type=ws&security=tls&sni=cdn.example.com&host=cdn.example.com&path=%2Fws&fp=chrome#WS-TLS"
        val link = LinkParser.parse(uri)
        assertNotNull(link)
        assertEquals("ws", link!!.network)
        assertEquals("tls", link.security)
        assertEquals("cdn.example.com", link.sni)
        assertEquals("cdn.example.com", link.hostHeader)
        assertEquals("/ws", link.path)
        assertEquals("chrome", link.fingerprint)
    }

    @Test
    fun shadowsocks2022PreservesColonsInPassword() {
        val keyPair = "k1Base64Key==:k2Base64Key=="
        val creds = b64("2022-blake3-aes-256-gcm:$keyPair")
        val link = LinkParser.parse("ss://$creds@ss2022.example.com:9443?type=tcp#SS2022")
        assertNotNull(link)
        assertEquals("2022-blake3-aes-256-gcm", link!!.method)
        assertEquals(keyPair, link.user)
        assertEquals(9443, link.port)

        val plain = LinkParser.parse("ss://2022-blake3-aes-256-gcm:part1:part2@ss2022.example.com:9443#Plain2022")
        assertNotNull(plain)
        assertEquals("2022-blake3-aes-256-gcm", plain!!.method)
        assertEquals("part1:part2", plain.user)
    }

    @Test
    fun shadowsocksParsesIpv6AndLegacyAllBase64() {
        val creds = b64("aes-128-gcm:ipv6pass")
        val ipv6 = LinkParser.parse("ss://$creds@[2001:db8::1]:8448?type=tcp#IPv6")
        assertNotNull(ipv6)
        assertEquals("2001:db8::1", ipv6!!.host)
        assertEquals(8448, ipv6.port)

        val legacy = LinkParser.parse("ss://${b64("aes-256-gcm:legacyPass@legacy.example.com:8388")}#Legacy")
        assertNotNull(legacy)
        assertEquals("legacy.example.com", legacy!!.host)
        assertEquals(8388, legacy.port)
        assertEquals("aes-256-gcm", legacy.method)
        assertEquals("legacyPass", legacy.user)
    }

    @Test
    fun xrayConfigEmitsStandardShadowsocksServersArray() {
        val creds = b64("aes-256-gcm:Pass123")
        val tcpLink = LinkParser.parse("ss://$creds@ss.example.com:8448?type=tcp#TCP")!!
        val tcpJson = JSONObject(XrayConfig.proxy(link = tcpLink, dns = listOf("1.1.1.1")))
        val tcpOutbound = tcpJson.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("shadowsocks", tcpOutbound.getString("protocol"))
        val servers = tcpOutbound.getJSONObject("settings").getJSONArray("servers")
        assertEquals(1, servers.length())
        val server = servers.getJSONObject(0)
        assertEquals("ss.example.com", server.getString("address"))
        assertEquals(8448, server.getInt("port"))
        assertEquals("aes-256-gcm", server.getString("method"))
        assertEquals("Pass123", server.getString("password"))
        assertEquals(8, server.getInt("level"))
        assertFalse(server.getBoolean("uot"))
        val tcpStream = tcpOutbound.getJSONObject("streamSettings")
        assertEquals("tcp", tcpStream.getString("network"))
        assertFalse(tcpStream.has("tlsSettings"))

        val wsLink = LinkParser.parse("ss://$creds@edge.example.com:443?type=ws&security=tls&sni=a.com&path=/ws#WS")!!
        val wsJson = JSONObject(XrayConfig.proxy(link = wsLink, dns = listOf("1.1.1.1")))
        val wsOutbound = wsJson.getJSONArray("outbounds").getJSONObject(0)
        val wsStream = wsOutbound.getJSONObject("streamSettings")
        assertEquals("ws", wsStream.getString("network"))
        assertEquals("tls", wsStream.getString("security"))
        assertEquals("a.com", wsStream.getJSONObject("tlsSettings").getString("serverName"))
        assertEquals("/ws", wsStream.getJSONObject("wsSettings").getString("path"))
    }

    @Test
    fun vpnConnectPolicyUsesTwentyFiveSecondTimeout() {
        assertEquals(25_000L, VpnConnectPolicy.TIMEOUT_MS)
        assertEquals(5_000L, VpnConnectPolicy.OS_VPN_GRACE_MS)
        assertTrue(VpnConnectPolicy.TIMEOUT_MESSAGE.contains("۲۵ ثانیه"))
    }

    @Test
    fun errorReportPolicyDeduplicatesWithinCooldownAndAttachesRealLogs() {
        val policy = ErrorReportPolicy(cooldownMs = 60_000L)
        assertTrue(policy.shouldReport("timeout", 1_000L))
        assertFalse(policy.shouldReport("timeout", 1_200L))
        assertFalse(policy.shouldReport("timeout", 60_999L))
        assertTrue(policy.shouldReport("different error", 1_500L))
        assertTrue(policy.shouldReport("timeout", 61_000L))

        val sampleLog = (1..60).joinToString("\n") { i -> "2026-12-29 03:00:00 xray line $i" }
        val built = ErrorReportPolicy.buildReportLogs("fallback summary", sampleLog, maxLines = 40, maxChars = 4000)
        assertTrue(built.contains("xray line 60"))
        assertFalse(built.contains("xray line 1\n"))

        val fallback = ErrorReportPolicy.buildReportLogs("fallback summary", "   \n  ")
        assertEquals("fallback summary", fallback)
    }

    @Test
    fun appUpdaterValidatesVersionAndHttpsUrl() {
        assertTrue(AppUpdater.isValidDownloadUrl("https://solan.mehransrv.ir/download/SolanVPN-universal.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("http://solan.mehransrv.ir/download/SolanVPN-universal.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("https://evil.example.com/download/SolanVPN-universal.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl("https://solan.mehransrv.ir@evil.example.com/SolanVPN.apk"))
        assertFalse(AppUpdater.isValidDownloadUrl(""))

        val newer = AppUpdateInfo(13, "2.0.11", "https://solan.mehransrv.ir/download/SolanVPN-universal.apk")
        val same = AppUpdateInfo(12, "2.0.10", "https://solan.mehransrv.ir/download/SolanVPN-universal.apk")
        val badUrl = AppUpdateInfo(13, "2.0.11", "http://solan.mehransrv.ir/download/SolanVPN-universal.apk")
        assertTrue(AppUpdater.isUpdateAvailable(12, newer))
        assertFalse(AppUpdater.isUpdateAvailable(12, same))
        assertFalse(AppUpdater.isUpdateAvailable(12, badUrl))
    }
}
