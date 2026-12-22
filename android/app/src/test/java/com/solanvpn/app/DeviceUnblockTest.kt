package com.solanvpn.app

import com.solanvpn.app.data.DeviceAccess
import com.solanvpn.app.data.DeviceRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceUnblockTest {
    @Test
    fun kickThenUnblockRestoresTheDeviceRow() {
        val phone = DeviceRow(7, "phone-a", "Pixel", 1.0, active = true, lastSeen = "", primary = true)
        val tablet = DeviceRow(8, "tablet-b", "Tab", 2.0, active = true, lastSeen = "")
        assertEquals("اخراج", DeviceAccess.actionLabel(phone.active))

        val blocked = DeviceAccess.markRevoked(listOf(phone, tablet), 7)
        val kicked = blocked.first { it.id == 7L }
        assertFalse(kicked.active)
        assertFalse(kicked.primary)
        assertEquals("رفع مسدودیت", DeviceAccess.actionLabel(kicked.active))
        assertTrue(blocked.first { it.id == 8L }.active)

        val restored = DeviceAccess.markUnblocked(blocked, 7).first { it.id == 7L }
        assertTrue(restored.active)
        assertEquals("اخراج", DeviceAccess.actionLabel(restored.active))
    }
}
