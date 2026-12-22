package com.solanvpn.app.data

object DeviceAccess {
    fun actionLabel(active: Boolean): String = if (active) "اخراج" else "رفع مسدودیت"

    fun markRevoked(devices: List<DeviceRow>, deviceRowId: Long): List<DeviceRow> =
        devices.map { device ->
            if (device.id == deviceRowId) device.copy(active = false, primary = false) else device
        }

    fun markUnblocked(devices: List<DeviceRow>, deviceRowId: Long): List<DeviceRow> =
        devices.map { device ->
            if (device.id == deviceRowId) device.copy(active = true) else device
        }
}
