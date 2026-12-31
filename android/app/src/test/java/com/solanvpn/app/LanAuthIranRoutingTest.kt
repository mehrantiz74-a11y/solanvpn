package com.solanvpn.app

import com.solanvpn.app.vpn.HotspotShare
import com.solanvpn.app.vpn.LanAuth
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.XrayConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanAuthIranRoutingTest {
    private val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp")!!

    private fun inbound(json: String, tag: String): JSONObject? {
        val inbounds = JSONObject(json).getJSONArray("inbounds")
        for (i in 0 until inbounds.length()) {
            val item = inbounds.getJSONObject(i)
            if (item.optString("tag") == tag) return item
        }
        return null
    }

    private fun rules(json: String): List<JSONObject> {
        val arr: JSONArray = JSONObject(json).getJSONObject("routing").getJSONArray("rules")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun iranIndex(json: String): Int = rules(json).indexOfFirst {
        it.optString("outboundTag") == "direct" && it.optJSONArray("domain")?.toString()?.contains("domain:ir") == true
    }

    @Test
    fun sharedProxyRequiresPasswordOnlyWhenSharedAndPasswordGiven() {
        val open = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true, lanPassword = "abc123")
        val mixed = inbound(open, "mixed-in")!!.getJSONObject("settings")
        assertEquals("password", mixed.getString("auth"))
        assertEquals("solan", mixed.getJSONArray("accounts").getJSONObject(0).getString("user"))
        assertEquals("abc123", mixed.getJSONArray("accounts").getJSONObject(0).getString("pass"))
        // Not shared: stays local and without auth.
        val closed = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = false, lanPassword = "abc123")
        assertEquals("noauth", inbound(closed, "mixed-in")!!.getJSONObject("settings").getString("auth"))
        // Default (no password) keeps old behaviour.
        val noPass = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true)
        assertEquals("noauth", inbound(noPass, "mixed-in")!!.getJSONObject("settings").getString("auth"))
    }

    @Test
    fun appInternalLocalPortsNeverRequireAuth() {
        val open = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true, lanPassword = "abc123")
        assertEquals("noauth", inbound(open, "socks-in")!!.getJSONObject("settings").getString("auth"))
        assertFalse(inbound(open, "http-in")!!.has("settings") && inbound(open, "http-in")!!.getJSONObject("settings").optString("auth") == "password")
        // Shared port equal to an internal port: that inbound is used by the app itself, so no auth.
        for (port in listOf(10808, 10809)) {
            val clash = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true, lanPort = port, lanPassword = "abc123")
            assertEquals("noauth", inbound(clash, "mixed-in")!!.getJSONObject("settings").getString("auth"))
            assertTrue(LanAuth.isInternalPort(port))
        }
        assertFalse(LanAuth.isInternalPort(8080))
        val dns = XrayConfig.dnsOnly(listOf("1.1.1.1"), allowLan = true, lanPassword = "abc123")
        assertEquals("password", inbound(dns, "mixed-in")!!.getJSONObject("settings").getString("auth"))
    }

    @Test
    fun rawJsonConfigAlsoGetsLanPassword() {
        val raw = """{"outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-1111-1111-111111111111"}}]}"""
        val rawLink = LinkParser.parse(raw)!!
        val json = XrayConfig.proxy(rawLink, listOf("1.1.1.1"), allowLan = true, lanPassword = "pw")
        assertEquals("password", inbound(json, "mixed-in")!!.getJSONObject("settings").getString("auth"))
    }

    @Test
    fun telegramQrCarriesCredentialsOnlyWhenGiven() {
        assertEquals("tg://socks?server=192.168.43.1&port=8080", HotspotShare.telegramPayload("192.168.43.1", 8080))
        assertEquals("tg://socks?server=192.168.43.1&port=8080&user=solan&pass=abc", HotspotShare.telegramPayload("192.168.43.1", 8080, "abc"))
    }

    @Test
    fun iranianDomainsGoDirectButNotInSanctionedOnlyMode() {
        val normal = XrayConfig.proxy(link, listOf("1.1.1.1"))
        val idx = iranIndex(normal)
        assertTrue(idx > 0)
        val list = rules(normal)
        // Iran rule comes before the catch-all proxy rule, and the catch-all is still proxy.
        val catchAll = list.indexOfLast { it.optString("network") == "tcp,udp" }
        assertTrue(idx < catchAll)
        assertEquals("proxy", list[catchAll].getString("outboundTag"))
        // IPv6 stays forced through the proxy first.
        val ipv6 = list.indexOfFirst { it.optJSONArray("ip")?.optString(0) == "::/0" }
        assertTrue(ipv6 in 0 until idx)
        assertEquals("proxy", list[ipv6].getString("outboundTag"))

        val sanctioned = XrayConfig.proxy(link, listOf("1.1.1.1"), listOf("google.com"))
        assertEquals(-1, iranIndex(sanctioned))
    }

    @Test
    fun adBlockingStaysAheadOfIranDirect() {
        val json = XrayConfig.proxy(link, listOf("1.1.1.1"), blockAds = true)
        val list = rules(json)
        val ads = list.indexOfFirst { it.optString("outboundTag") == "block" }
        assertTrue(ads >= 0)
        assertTrue(ads < iranIndex(json))
    }

    @Test
    fun rawJsonConfigGetsIranDirectAndADirectOutbound() {
        val raw = """{"outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-1111-1111-111111111111"}}]}"""
        val rawLink = LinkParser.parse(raw)!!
        val json = XrayConfig.proxy(rawLink, listOf("1.1.1.1"))
        assertTrue(iranIndex(json) >= 0)
        val outs = JSONObject(json).getJSONArray("outbounds")
        assertTrue((0 until outs.length()).any { outs.getJSONObject(it).optString("tag") == "direct" })
        val sanctioned = XrayConfig.proxy(rawLink, listOf("1.1.1.1"), listOf("google.com"))
        assertEquals(-1, iranIndex(sanctioned))
    }
}
