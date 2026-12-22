package com.solanvpn.app.data

import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

object DeviceFingerprint {
    private val widevine = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

    fun of(context: Context): String = sha256Hex(material(androidId(context), widevineId()))

    fun material(androidId: String, widevineId: String): String {
        val id = androidId.trim()
        val drm = widevineId.trim()
        return when {
            id.isNotBlank() && drm.isNotBlank() -> "$id|$drm"
            id.isNotBlank() -> id
            drm.isNotBlank() -> drm
            else -> "solan-unknown-device"
        }
    }

    fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun androidId(context: Context): String = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    }.getOrDefault("")

    private fun widevineId(): String = runCatching {
        val drm = MediaDrm(widevine)
        try {
            drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID).joinToString("") { byte -> "%02x".format(byte) }
        } finally {
            if (Build.VERSION.SDK_INT >= 28) drm.close() else @Suppress("DEPRECATION") drm.release()
        }
    }.getOrDefault("")
}
