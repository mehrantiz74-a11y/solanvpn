package com.solanvpn.app.data

import org.json.JSONArray
import org.json.JSONObject

object DnsCatalog {
    val builtIn: List<DnsPreset> = listOf(
        DnsPreset(-1, "شکن (تحریم‌شکن)", "sanction", "178.22.122.100", "185.51.200.2"),
        DnsPreset(-2, "الکترو (گیم و تحریم‌شکن)", "game", "78.157.42.100", "78.157.42.101"),
        DnsPreset(-3, "رادار گیم (کاهش پینگ بازی)", "game", "10.202.10.10", "10.202.10.11"),
        DnsPreset(-4, "۴۰۳ آنلاین (تحریم‌شکن و برنامه‌نویسی)", "sanction", "10.202.10.202", "10.202.10.102"),
        DnsPreset(-5, "بگذر (تحریم‌شکن)", "sanction", "185.55.226.26", "185.55.225.25"),
        DnsPreset(-6, "کلودفلر (پرسرعت جهانی)", "general", "1.1.1.1", "1.0.0.1"),
        DnsPreset(-7, "گوگل (پایدار جهانی)", "general", "8.8.8.8", "8.8.4.4"),
        DnsPreset(-8, "ادگارد (مسدودسازی تبلیغات)", "general", "94.140.14.14", "94.140.15.15"),
        DnsPreset(-9, "Quad9 (امنیت و حریم خصوصی)", "general", "9.9.9.9", "149.112.112.112"),
    )

    fun parse(array: JSONArray?): List<DnsPreset> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val primary = row.optString("primary_ip").ifBlank { row.optString("primary") }
            if (primary.isBlank()) return@mapNotNull null
            DnsPreset(
                id = row.optLong("id"),
                name = row.optString("name"),
                group = row.optString("group").ifBlank { row.optString("group_name") },
                primary = primary,
                secondary = row.optString("secondary_ip").ifBlank { row.optString("secondary") },
            )
        }
    }

    fun encode(presets: List<DnsPreset>): String {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(
                JSONObject()
                    .put("id", preset.id)
                    .put("name", preset.name)
                    .put("group", preset.group)
                    .put("primary_ip", preset.primary)
                    .put("secondary_ip", preset.secondary),
            )
        }
        return array.toString()
    }

    fun decode(raw: String): List<DnsPreset> {
        if (raw.isBlank()) return emptyList()
        return runCatching { parse(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    fun usable(remote: List<DnsPreset>, cached: List<DnsPreset>): List<DnsPreset> {
        return remote.ifEmpty { cached.ifEmpty { builtIn } }
    }

    fun sorted(presets: List<DnsPreset>, pings: Map<Long, Int>): List<DnsPreset> {
        if (pings.isEmpty()) return presets
        return presets.sortedWith(
            compareBy<DnsPreset> { preset ->
                val ms = pings[preset.id]
                if (ms == null || ms < 0) Int.MAX_VALUE else ms
            }.thenBy { it.name },
        )
    }

    fun fastest(presets: List<DnsPreset>, pings: Map<Long, Int>): DnsPreset? {
        return presets
            .mapNotNull { preset -> pings[preset.id]?.takeIf { it >= 0 }?.let { preset to it } }
            .minByOrNull { it.second }
            ?.first
    }
}
