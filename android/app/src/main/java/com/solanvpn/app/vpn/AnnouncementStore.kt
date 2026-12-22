package com.solanvpn.app.vpn

import android.content.Context
import com.solanvpn.app.data.NewsItem
import com.solanvpn.app.security.KeyVault
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

object AnnounceSession {
    fun save(context: Context, apiBase: String, token: String) {
        if (apiBase.isBlank() || token.isBlank()) {
            clear(context)
            return
        }
        val json = JSONObject().put("api_base", apiBase).put("token", token).toString()
        val blob = KeyVault.cipher(context).encrypt(json.toByteArray())
        File(context.filesDir, "announce-session.bin").writeBytes(blob)
    }

    fun load(context: Context): Pair<String, String>? {
        val file = File(context.filesDir, "announce-session.bin")
        if (!file.exists()) return null
        return try {
            val json = JSONObject(String(KeyVault.cipher(context).decrypt(file.readBytes())))
            val base = com.solanvpn.app.data.canonicalApiBase(json.optString("api_base"))
            val token = json.optString("token")
            if (base.isBlank() || token.isBlank()) null else base to token
        } catch (_: Throwable) {
            null
        }
    }

    fun clear(context: Context) {
        File(context.filesDir, "announce-session.bin").delete()
    }
}

object DeliveredAnnouncements {
    fun prime(context: Context, ids: Collection<Long>) {
        locked(context) { file ->
            if (primed(file)) return@locked
            val next = readIds(file) + ids
            write(file, next, primed = true)
        }
    }

    fun claim(context: Context, id: Long): Boolean {
        if (id <= 0L) return false
        return locked(context) { file ->
            val ids = readIds(file)
            if (id in ids) return@locked false
            write(file, ids + id, primed = primed(file))
            true
        }
    }

    private fun primed(file: File): Boolean = file.exists() && file.readText().lineSequence().any { it == "primed" }

    private fun readIds(file: File): Set<Long> {
        if (!file.exists()) return emptySet()
        return file.readLines().mapNotNull { it.toLongOrNull() }.toSet()
    }

    private fun write(file: File, ids: Set<Long>, primed: Boolean) {
        val body = buildString {
            if (primed) append("primed\n")
            ids.sorted().forEach { append(it).append('\n') }
        }
        file.writeText(body)
    }

    private fun <T> locked(context: Context, block: (File) -> T): T {
        val file = File(context.filesDir, "announcements-delivered.txt")
        val lockFile = File(context.filesDir, "announcements-delivered.lock")
        RandomAccessFile(lockFile, "rw").channel.use { channel ->
            channel.lock().use { return block(file) }
        }
    }
}

object AnnouncementInbox {
    fun deliver(context: Context, item: NewsItem): Boolean {
        if (!DeliveredAnnouncements.claim(context, item.id)) return false
        AnnouncementNotifier.show(context, item)
        return true
    }
}
