package com.solanvpn.app.data

import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import java.io.File
import java.security.MessageDigest
import java.util.UUID

object DeviceFingerprint {
    private val widevine = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

    private const val FALLBACK_FILE = "device-fallback-id"

    fun of(context: Context): String {
        val id = androidId(context)
        val drm = widevineId()
        // Neither hardware identifier is readable: use a random ID stored on this
        // installation so different devices never share one fingerprint.
        val fallback = if (id.trim().isBlank() && drm.trim().isBlank()) persistedFallbackId(context.filesDir) else ""
        return sha256Hex(material(id, drm, fallback))
    }

    fun material(androidId: String, widevineId: String, fallbackId: String = ""): String {
        val id = androidId.trim()
        val drm = widevineId.trim()
        return when {
            id.isNotBlank() && drm.isNotBlank() -> "$id|$drm"
            id.isNotBlank() -> id
            drm.isNotBlank() -> drm
            else -> fallbackId.trim().ifBlank { "solan-unknown-device" }
        }
    }

    /** Reads the stored random fallback ID, or creates and saves a new UUID once. */
    fun persistedFallbackId(dir: File): String {
        val file = File(dir, FALLBACK_FILE)
        val existing = runCatching { if (file.isFile) file.readText().trim() else "" }.getOrDefault("")
        if (existing.isNotBlank()) return existing
        val created = UUID.randomUUID().toString()
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$FALLBACK_FILE.tmp")
            tmp.writeText(created)
            if (!tmp.renameTo(file)) {
                file.writeText(created)
                tmp.delete()
            }
        }
        // Another process may have written first; prefer whatever is stored now.
        val stored = runCatching { if (file.isFile) file.readText().trim() else "" }.getOrDefault("")
        return stored.ifBlank { created }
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
