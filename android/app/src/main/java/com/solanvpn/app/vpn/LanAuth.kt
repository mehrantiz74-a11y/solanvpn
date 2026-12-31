package com.solanvpn.app.vpn

import android.content.Context
import java.io.File
import java.security.SecureRandom

/**
 * Username/password for the proxy shared on the local network / hotspot.
 * File-backed so the UI process and the :vpn process both see the same value.
 *
 * Default is OFF: phones that set the Wi-Fi proxy manually (Android/iPhone system
 * proxy settings) cannot send a proxy username/password, so turning it on by default
 * would silently break sharing for existing users. The user can turn it on in the
 * hotspot screen, where the credentials are shown and can be copied.
 */
object LanAuth {
    const val USER = "solan"
    private const val PASSWORD_FILE = "lan-proxy-password"
    private const val ON_FILE = "lan-proxy-auth-on"
    private const val CHARS = "abcdefghjkmnpqrstuvwxyz23456789"

    @Synchronized
    fun password(context: Context): String {
        val file = File(context.filesDir, PASSWORD_FILE)
        val saved = runCatching { file.readText().trim() }.getOrDefault("")
        if (saved.isNotEmpty()) return saved
        val random = SecureRandom()
        val created = String(CharArray(10) { CHARS[random.nextInt(CHARS.length)] })
        runCatching { file.writeText(created) }
        return created
    }

    fun enabled(context: Context): Boolean = File(context.filesDir, ON_FILE).exists()

    fun setEnabled(context: Context, on: Boolean) {
        val file = File(context.filesDir, ON_FILE)
        if (on) {
            password(context)
            runCatching { file.createNewFile() }
        } else {
            file.delete()
        }
    }

    /**
     * Ports the app itself uses on localhost without credentials: the post-connect
     * HTTP data check and the overlay ping. If the shared port is one of these, the
     * shared inbound IS the internal one, so it must stay unauthenticated.
     */
    fun isInternalPort(lanPort: Int): Boolean {
        val port = XrayConfig.cleanLanPort(lanPort)
        return port == XrayConfig.SOCKS_PORT || port == XrayConfig.HTTP_PORT
    }

    /** Password to put into the Xray config; empty means no authentication. */
    fun forConfig(context: Context, lanPort: Int): String =
        if (enabled(context) && !isInternalPort(lanPort)) password(context) else ""
}
