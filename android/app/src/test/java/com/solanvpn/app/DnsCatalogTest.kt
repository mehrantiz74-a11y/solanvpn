package com.solanvpn.app

import com.solanvpn.app.data.DnsCatalog
import com.solanvpn.app.data.DnsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsCatalogTest {
    @Test
    fun builtInListIsNeverEmptyAndFastestResponderSortsFirst() {
        assertEquals(9, DnsCatalog.builtIn.size)
        assertEquals("178.22.122.100", DnsCatalog.builtIn.first().primary)
        assertTrue(DnsCatalog.usable(emptyList(), emptyList()).isNotEmpty())
        val cached = DnsCatalog.decode(DnsCatalog.encode(DnsCatalog.builtIn))
        assertEquals(DnsCatalog.builtIn.map { it.primary }, cached.map { it.primary })
        val slow = DnsPreset(1, "کند", "general", "1.1.1.1", "")
        val fast = DnsPreset(2, "سریع", "general", "8.8.8.8", "")
        val dead = DnsPreset(3, "قطع", "general", "9.9.9.9", "")
        val pings = mapOf(1L to 80, 2L to 20, 3L to -1)
        assertEquals(listOf(2L, 1L, 3L), DnsCatalog.sorted(listOf(slow, fast, dead), pings).map { it.id })
        assertEquals(2L, DnsCatalog.fastest(listOf(slow, fast, dead), pings)?.id)
    }
}
