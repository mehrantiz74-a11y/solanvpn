package com.solanvpn.app

import com.solanvpn.app.vpn.HotspotClients
import com.solanvpn.app.vpn.HotspotPermission
import com.solanvpn.app.vpn.LanAddress
import com.solanvpn.app.vpn.LanCandidate
import com.solanvpn.app.vpn.LinkParser
import com.solanvpn.app.vpn.XrayConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotShareTest {
    private fun inbound(json: String, tag: String): JSONObject {
        val inbounds = JSONObject(json).getJSONArray("inbounds")
        for (i in 0 until inbounds.length()) {
            val item = inbounds.getJSONObject(i)
            if (item.optString("tag") == tag) return item
        }
        error("missing inbound $tag")
    }

    @Test
    fun hotspotShareBindsLanProxyToAllInterfacesOnlyWhenEnabled() {
        val link = LinkParser.parse("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=reality&pbk=PUBLIC&sid=ab&type=tcp")!!
        val closed = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = false)
        val open = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true)
        assertEquals("127.0.0.1", inbound(closed, "socks-in").getString("listen"))
        assertEquals("127.0.0.1", inbound(closed, "http-in").getString("listen"))
        assertEquals(10808, inbound(closed, "socks-in").getInt("port"))
        assertEquals(10809, inbound(closed, "http-in").getInt("port"))
        assertEquals("mixed", inbound(closed, "mixed-in").getString("protocol"))
        assertEquals(8080, inbound(closed, "mixed-in").getInt("port"))
        assertEquals("127.0.0.1", inbound(closed, "mixed-in").getString("listen"))
        assertEquals("0.0.0.0", inbound(open, "mixed-in").getString("listen"))
        assertEquals("127.0.0.1", inbound(open, "socks-in").getString("listen"))
        assertFalse(closed.contains("\"listen\":\"0.0.0.0\""))
        assertTrue(open.contains("\"listen\":\"0.0.0.0\""))
        val custom = XrayConfig.proxy(link, listOf("1.1.1.1"), allowLan = true, lanPort = 2080)
        assertEquals(2080, inbound(custom, "mixed-in").getInt("port"))
        assertEquals("0.0.0.0", inbound(custom, "mixed-in").getString("listen"))
        val dnsOpen = XrayConfig.dnsOnly(listOf("1.1.1.1"), allowLan = true, lanPort = 1080)
        assertEquals(1080, inbound(dnsOpen, "mixed-in").getInt("port"))
        assertEquals("0.0.0.0", inbound(dnsOpen, "mixed-in").getString("listen"))
        val raw = """{"outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-1111-1111-111111111111"}}]}"""
        val rawLink = LinkParser.parse(raw)!!
        assertEquals("0.0.0.0", inbound(XrayConfig.proxy(rawLink, listOf("1.1.1.1"), allowLan = true), "mixed-in").getString("listen"))
        assertEquals("127.0.0.1", inbound(XrayConfig.proxy(rawLink, listOf("1.1.1.1"), allowLan = false), "mixed-in").getString("listen"))
    }

    @Test
    fun hotspotAddressPrefersTetherInterfaceOverOrdinaryLan() {
        val picked = LanAddress.pick(
            listOf(
                LanCandidate("wlan0", "192.168.1.20"),
                LanCandidate("ap0", "192.168.43.1"),
                LanCandidate("rmnet0", "10.12.0.8"),
            ),
        )
        assertEquals("192.168.43.1", picked)
        assertEquals(0, LanAddress.rank(LanCandidate("swlan0", "192.168.49.1")))
        assertEquals(1, LanAddress.rank(LanCandidate("wlan0", "192.168.1.20")))
    }

    @Test
    fun connectedClientsComeOnlyFromRealProxySocketsAndArpPeers() {
        val tcp = """
            sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
             0: 0100007F:2A39 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 1
             1: 0100007F:2A39 1701A8C0:C001 01 00000000:00000000 00:00000000 00000000     0        0 2
             2: 0100007F:2A38 2101A8C0:C002 01 00000000:00000000 00:00000000 00000000     0        0 3
             3: 0100007F:01BB 1701A8C0:C003 01 00000000:00000000 00:00000000 00000000     0        0 4
        """.trimIndent()
        assertEquals(listOf("192.168.1.23", "192.168.1.33"), HotspotClients.proxyPeers(tcp))
        val arp = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.168.43.1     0x1         0x2         00:11:22:33:44:55     *        ap0
            192.168.43.88    0x1         0x2         aa:bb:cc:dd:ee:ff     *        ap0
            192.168.43.99    0x1         0x0         00:00:00:00:00:00     *        ap0
            10.0.0.8         0x1         0x2         11:22:33:44:55:66     *        rmnet0
        """.trimIndent()
        assertEquals(listOf("192.168.43.88"), HotspotClients.arpPeers(arp, ownIps = setOf("192.168.43.1")))
        assertEquals("android.permission.NEARBY_WIFI_DEVICES", HotspotPermission.runtimePermission(33))
        assertEquals("android.permission.ACCESS_FINE_LOCATION", HotspotPermission.runtimePermission(31))
        assertEquals(null, HotspotPermission.runtimePermission(24))
    }

    @Test
    fun wifiAndTelegramPayloadsEscapeAndPortsStayInRange() {
        assertEquals(
            "WIFI:T:WPA;S:Solan\\;Share;P:pa\\:ss\\\\word;;",
            com.solanvpn.app.vpn.HotspotShare.wifiPayload("Solan;Share", "pa:ss\\word"),
        )
        assertEquals("tg://socks?server=10.195.56.104&port=8080", com.solanvpn.app.vpn.HotspotShare.telegramPayload("10.195.56.104", 8080))
        assertEquals(8080, com.solanvpn.app.vpn.HotspotShare.validPort("8080"))
        assertEquals(null, com.solanvpn.app.vpn.HotspotShare.validPort("80"))
        assertEquals(null, com.solanvpn.app.vpn.HotspotShare.validPort("70000"))
        val matrix = com.solanvpn.app.ui.QrMatrix.of(com.solanvpn.app.vpn.HotspotShare.wifiPayload("AndroidShare", "kuwfcdbhaeg"))
        assertTrue(matrix.size >= 21)
        assertTrue(matrix.any { row -> row.any { it } })
        assertTrue(matrix.any { row -> row.any { dark -> !dark } })
    }
}
