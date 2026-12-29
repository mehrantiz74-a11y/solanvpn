package com.solanvpn.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URI

/**
 * Checks whether a newer SolanVPN release is available and opens the official
 * HTTPS download link in the user's browser (no REQUEST_INSTALL_PACKAGES).
 */
object AppUpdater {
    private val ALLOWED_HOSTS = setOf("solan.mehransrv.ir")

    fun isValidDownloadUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!parsed.scheme.equals("https", ignoreCase = true)) return false
        val host = parsed.host?.lowercase() ?: return false
        if (host !in ALLOWED_HOSTS) return false
        if (!parsed.userInfo.isNullOrEmpty()) return false
        return true
    }

    fun isUpdateAvailable(currentVersionCode: Int, remote: AppUpdateInfo?): Boolean {
        if (remote == null) return false
        if (remote.versionCode <= currentVersionCode) return false
        if (remote.versionName.isBlank()) return false
        return isValidDownloadUrl(remote.downloadUrl)
    }

    fun openDownloadInBrowser(context: Context, url: String) {
        require(isValidDownloadUrl(url)) { "نشانی دانلود معتبر نیست" }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
