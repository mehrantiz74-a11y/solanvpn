package com.solanvpn.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.solanvpn.app.security.KeyVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

val Context.solanStore by preferencesDataStore(name = "solan")

const val DEFAULT_API_BASE_URL = "https://solan.mehransrv.ir"

fun canonicalApiBase(raw: String?): String {
    val clean = raw.orEmpty().trim().trimEnd('/')
    if (clean.isBlank() || clean == "http://185.252.151.77" || clean == "https://185.252.151.77") {
        return DEFAULT_API_BASE_URL
    }
    return clean
}

data class Prefs(
    val apiBase: String = DEFAULT_API_BASE_URL,
    val token: String = "",
    val deviceId: String = "",
    val favorites: Set<Long> = emptySet(),
    val excluded: Set<String> = emptySet(),
    val autoConnect: Boolean = false,
    val overlay: Boolean = false,
    val overlaySeconds: Int = 2,
    val overlayHost: String = "1.1.1.1",
    val overlayX: Int = 48,
    val overlayY: Int = 220,
    val selectedServer: Long = 0L,
    val smart: Boolean = true,
    val sanctionedOnly: Boolean = false,
    val seenNews: Long = 0L,
    val lastNotified: Long = 0L,
    val readNews: Set<Long> = emptySet(),
    val whatsappUrl: String = "",
    val telegramUrl: String = "",
    val instagramUrl: String = "",
    val dnsServers: List<String> = emptyList(),
    val routeDomains: List<String> = emptyList(),
    val crashAutoSend: Boolean = true,
    val language: String = "fa",
    val theme: String = "cosmic",
    val guideSeen: Boolean = false,
    val bootReconnect: Boolean = false,
    val lastConnected: Boolean = false,
    val fragment: String = "off",
    val reconnectDrop: Boolean = true,
    val failover: Boolean = true,
    val pingAlert: Boolean = false,
    val blockAds: Boolean = false,
    val notifyChrono: Boolean = true,
    val notifySpeed: Boolean = true,
    val brandIcon: String = "shield",
    val hotspotProxyEnabled: Boolean = false,
    val hotspotAuto: Boolean = false,
    val hotspotAlwaysOn: Boolean = false,
    val hotspotPort: Int = 8080,
    val selectedDnsId: Long = 0L,
    val dnsCache: String = "",
) {
    fun allowLan(hotspotUp: Boolean): Boolean =
        hotspotProxyEnabled || hotspotAlwaysOn || (hotspotAuto && hotspotUp)
}

class PrefsStore(private val context: Context) {
    val flow: Flow<Prefs> = context.solanStore.data.map { it.toPrefs() }

    suspend fun current(): Prefs {
        val prefs = context.solanStore.data.first().toPrefs()
        val fingerprint = DeviceFingerprint.of(context)
        if (prefs.token.isNotBlank() && prefs.deviceId.isNotBlank()) return prefs
        if (prefs.deviceId == fingerprint) return prefs
        context.solanStore.edit { it[Keys.deviceId] = fingerprint }
        return prefs.copy(deviceId = fingerprint)
    }

    suspend fun update(block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.solanStore.edit { block(it) }
    }

    private fun Preferences.toPrefs(): Prefs {
        val overlay = overlaySaved()
        return Prefs(
        apiBase = canonicalApiBase(this[Keys.apiBase]),
        token = this[Keys.token].orEmpty(),
        deviceId = this[Keys.deviceId].orEmpty(),
        favorites = this[Keys.favorites].orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
        excluded = this[Keys.excluded].orEmpty(),
        autoConnect = this[Keys.autoConnect] == true,
        overlay = overlay.enabled,
        overlaySeconds = overlay.intervalSec,
        overlayHost = overlay.target,
        overlayX = overlay.x,
        overlayY = overlay.y,
        selectedServer = this[Keys.selectedServer] ?: 0L,
        smart = this[Keys.smart] != false,
        sanctionedOnly = this[Keys.sanctioned] == true,
        seenNews = this[Keys.seenNews] ?: 0L,
        lastNotified = this[Keys.lastNotified] ?: 0L,
        readNews = this[Keys.readNews].orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
        whatsappUrl = this[Keys.whatsapp].orEmpty(),
        telegramUrl = this[Keys.telegram].orEmpty(),
        instagramUrl = this[Keys.instagram].orEmpty(),
        dnsServers = this[Keys.dnsServers].orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() },
        routeDomains = this[Keys.routeDomains].orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() },
        crashAutoSend = this[Keys.crashAutoSend] != false,
        language = this[Keys.language].orEmpty().ifBlank { "fa" },
        theme = this[Keys.theme].orEmpty().ifBlank { "cosmic" },
        guideSeen = this[Keys.guideSeen] == true,
        bootReconnect = this[Keys.bootReconnect] ?: (this[Keys.autoConnect] == true),
        lastConnected = this[Keys.lastConnected] == true,
        fragment = this[Keys.fragment].orEmpty().ifBlank { "off" },
        reconnectDrop = this[Keys.reconnectDrop] != false,
        failover = this[Keys.failover] != false,
        pingAlert = this[Keys.pingAlert] == true,
        blockAds = this[Keys.blockAds] == true,
        notifyChrono = this[Keys.notifyChrono] != false,
        notifySpeed = this[Keys.notifySpeed] != false,
        brandIcon = this[Keys.brandIcon].orEmpty().ifBlank { "shield" },
        hotspotProxyEnabled = this[Keys.hotspotProxyEnabled] == true,
        hotspotAuto = this[Keys.hotspotAuto] == true,
        hotspotAlwaysOn = this[Keys.hotspotAlwaysOn] == true,
        hotspotPort = (this[Keys.hotspotPort] ?: 8080).let { if (it in 1024..65535) it else 8080 },
        selectedDnsId = this[Keys.selectedDnsId] ?: 0L,
        dnsCache = this[Keys.dnsCache].orEmpty(),
        )
    }

    private fun Preferences.overlaySaved() = com.solanvpn.app.vpn.OverlayPing.restore(
        enabled = this[Keys.overlay],
        seconds = this[Keys.overlaySeconds],
        host = this[Keys.overlayHost],
        x = this[Keys.overlayX],
        y = this[Keys.overlayY],
    )

    object Keys {
        val apiBase = stringPreferencesKey("api_base")
        val token = stringPreferencesKey("token")
        val deviceId = stringPreferencesKey("device_id")
        val favorites = stringSetPreferencesKey("favorites")
        val excluded = stringSetPreferencesKey("excluded")
        val autoConnect = booleanPreferencesKey("auto_connect")
        val overlay = booleanPreferencesKey("overlay")
        val overlaySeconds = intPreferencesKey("overlay_seconds")
        val overlayHost = stringPreferencesKey("overlay_host")
        val overlayX = intPreferencesKey("overlay_x")
        val overlayY = intPreferencesKey("overlay_y")
        val selectedServer = longPreferencesKey("selected_server")
        val smart = booleanPreferencesKey("smart")
        val sanctioned = booleanPreferencesKey("sanctioned")
        val seenNews = longPreferencesKey("seen_news")
        val lastNotified = longPreferencesKey("last_notified")
        val readNews = stringSetPreferencesKey("read_news")
        val whatsapp = stringPreferencesKey("support_whatsapp")
        val telegram = stringPreferencesKey("support_telegram")
        val instagram = stringPreferencesKey("support_instagram")
        val dnsServers = stringPreferencesKey("dns_servers")
        val routeDomains = stringPreferencesKey("route_domains")
        val crashAutoSend = booleanPreferencesKey("crash_auto_send")
        val language = stringPreferencesKey("language")
        val theme = stringPreferencesKey("theme")
        val guideSeen = booleanPreferencesKey("guide_seen")
        val bootReconnect = booleanPreferencesKey("boot_reconnect")
        val lastConnected = booleanPreferencesKey("last_connected")
        val fragment = stringPreferencesKey("fragment")
        val reconnectDrop = booleanPreferencesKey("reconnect_drop")
        val failover = booleanPreferencesKey("failover")
        val pingAlert = booleanPreferencesKey("ping_alert")
        val blockAds = booleanPreferencesKey("block_ads")
        val notifyChrono = booleanPreferencesKey("notify_chrono")
        val notifySpeed = booleanPreferencesKey("notify_speed")
        val brandIcon = stringPreferencesKey("brand_icon")
        val hotspotProxyEnabled = booleanPreferencesKey("hotspot_proxy")
        val hotspotAuto = booleanPreferencesKey("hotspot_auto")
        val hotspotAlwaysOn = booleanPreferencesKey("hotspot_always")
        val hotspotPort = intPreferencesKey("hotspot_port")
        val selectedDnsId = longPreferencesKey("selected_dns")
        val dnsCache = stringPreferencesKey("dns_cache")
    }
}

class CacheStore(context: Context) {
    private val file = File(context.filesDir, "session.bin")
    private val cipher = KeyVault.cipher(context)

    fun save(session: CachedSession) {
        val servers = JSONArray()
        session.servers.forEach { node ->
            servers.put(
                JSONObject()
                    .put("id", node.id)
                    .put("name", node.name)
                    .put("country_code", node.countryCode)
                    .put("country_name", node.countryName)
                    .put("operator_tag", node.operatorTag)
                    .put("is_dedicated", node.dedicated)
                    .put("is_ai", node.ai)
                    .put("is_recommended", node.recommended)
                    .put("config_uri", node.configUri)
                    .put("host", node.host)
                    .put("port", node.port)
                    .put("masked_ip", node.maskedIp)
                    .put("protocol", node.protocol),
            )
        }
        val account = session.account
        val root = JSONObject()
            .put("token", session.token)
            .put("api_base", session.apiBase)
            .put(
                "account",
                JSONObject()
                    .put("username", account.username)
                    .put("status", account.status)
                    .put("is_active", account.isActive)
                    .put("expires_at", account.expiresAt)
                    .put("remaining_days", account.remainingDays)
                    .put("remaining_seconds", account.remainingSeconds)
                    .put("traffic_used_gb", account.trafficUsedGb)
                    .put("is_unlimited", account.unlimited)
                    .put("remaining_label", account.remainingLabel)
                    .put("masked_ip", account.maskedIp)
                    .put("max_devices", account.maxDevices)
                    .put("is_guest", account.isGuest)
                    .put("subscription_key", account.subscriptionKey)
                    .put("referral_code", account.referralCode)
                    .put("referred", account.referred)
                    .put("used_bytes", account.usedBytes)
                    .put("traffic_reset_epoch", account.trafficResetEpoch)
                    .put("traffic_limit_bytes", account.trafficLimitBytes ?: JSONObject.NULL)
                    .put("created_at", account.createdAt)
                    .put("traffic_limit_gb", account.trafficLimitGb ?: JSONObject.NULL),
            )
            .put("servers", servers)
        file.writeBytes(cipher.encrypt(root.toString().toByteArray()))
    }

    fun load(): CachedSession? {
        if (!file.exists()) return null
        return try {
            val json = JSONObject(String(cipher.decrypt(file.readBytes())))
            val account = json.optJSONObject("account") ?: JSONObject()
            val servers = json.optJSONArray("servers") ?: JSONArray()
            CachedSession(
                token = json.optString("token"),
                apiBase = canonicalApiBase(json.optString("api_base")),
                account = Account(
                    username = account.optString("username"),
                    status = account.optString("status"),
                    isActive = account.optBoolean("is_active"),
                    expiresAt = account.optString("expires_at"),
                    remainingDays = account.optInt("remaining_days"),
                    remainingSeconds = account.optLong("remaining_seconds"),
                    trafficUsedGb = account.optDouble("traffic_used_gb"),
                    unlimited = account.optBoolean("is_unlimited"),
                    remainingLabel = account.optString("remaining_label"),
                    maskedIp = account.optString("masked_ip"),
                    maxDevices = account.optInt("max_devices"),
                    isGuest = account.optBoolean("is_guest"),
                    subscriptionKey = account.optString("subscription_key"),
                    referralCode = account.optString("referral_code"),
                    referred = account.optBoolean("referred"),
                    usedBytes = account.optLong("used_bytes"),
                    trafficResetEpoch = account.optLong("traffic_reset_epoch"),
                    trafficLimitBytes = if (account.isNull("traffic_limit_bytes")) null else account.optLong("traffic_limit_bytes"),
                    createdAt = account.optString("created_at"),
                    trafficLimitGb = if (account.isNull("traffic_limit_gb")) null else account.optDouble("traffic_limit_gb"),
                ),
                servers = (0 until servers.length()).map { index ->
                    val row = servers.getJSONObject(index)
                    ServerNode(
                        row.optLong("id"),
                        row.optString("name"),
                        row.optString("country_code"),
                        row.optString("country_name"),
                        row.optString("operator_tag"),
                        row.optBoolean("is_dedicated"),
                        row.optBoolean("is_ai"),
                        row.optBoolean("is_recommended"),
                        row.optString("config_uri"),
                        row.optString("host"),
                        row.optInt("port"),
                        row.optString("masked_ip"),
                        row.optString("protocol"),
                    )
                },
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun clear() {
        if (file.exists()) file.delete()
    }
}

data class HistoryEntry(
    val id: Long,
    val kind: String,
    val title: String,
    val country: String,
    val startedAt: Long,
    val durationMs: Long,
    val ping: Int,
    val up: Long,
    val down: Long,
)

class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "history.json")

    fun read(): List<HistoryEntry> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).map { index ->
                val row = array.getJSONObject(index)
                HistoryEntry(
                    row.optLong("id"),
                    row.optString("kind"),
                    row.optString("title"),
                    row.optString("country"),
                    row.optLong("started"),
                    row.optLong("duration"),
                    row.optInt("ping"),
                    row.optLong("up"),
                    row.optLong("down"),
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun add(entry: HistoryEntry) {
        val all = (listOf(entry) + read()).take(200)
        val array = JSONArray()
        all.forEach { row ->
            array.put(
                JSONObject()
                    .put("id", row.id)
                    .put("kind", row.kind)
                    .put("title", row.title)
                    .put("country", row.country)
                    .put("started", row.startedAt)
                    .put("duration", row.durationMs)
                    .put("ping", row.ping)
                    .put("up", row.up)
                    .put("down", row.down),
            )
        }
        file.writeText(array.toString())
    }

    fun clear() {
        if (file.exists()) file.delete()
    }
}

object VpnFiles {
    fun writeDesired(
        context: Context,
        config: String,
        mode: String,
        title: String,
        excluded: List<String>,
        allowed: List<String>,
        dns: List<String>,
        serverId: Long = 0L,
        autoSelect: Boolean = false,
        countryFilter: String = "",
        attemptId: Long = 0L,
    ) {
        val json = JSONObject()
            .put("config", config)
            .put("mode", mode)
            .put("title", title)
            .put("excluded", JSONArray(excluded))
            .put("allowed", JSONArray(allowed))
            .put("dns", JSONArray(dns.filter { it.isNotBlank() }))
            .put("serverId", serverId)
            .put("autoSelect", autoSelect)
            .put("countryFilter", countryFilter)
            .put("attemptId", attemptId)
        val blob = KeyVault.cipher(context).encrypt(json.toString().toByteArray())
        File(context.filesDir, "vpn-run.bin").writeBytes(blob)
        File(context.filesDir, "vpn-desired.flag").writeText("1")
    }

    fun clearDesired(context: Context) {
        File(context.filesDir, "vpn-desired.flag").delete()
    }

    fun savedAllowedApps(saved: JSONObject?): List<String> {
        val array = saved?.optJSONArray("allowed") ?: return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val pkg = array.optString(i)
            if (pkg.isNotBlank()) result.add(pkg)
        }
        return result
    }

    /**
     * "Only these apps" from the most recent connection. The encrypted file remains
     * after the active flag is cleared, and boot reconnect can still start a new one.
     * If a saved file exists but cannot be read, throw so boot does not fall back
     * to sending every app through the tunnel.
     */
    fun bootAllowedApps(context: Context): List<String> {
        val blob = File(context.filesDir, "vpn-run.bin")
        if (!blob.exists()) return emptyList()
        return savedAllowedApps(JSONObject(String(KeyVault.cipher(context).decrypt(blob.readBytes()))))
    }

    fun desired(context: Context): JSONObject? {
        val flag = File(context.filesDir, "vpn-desired.flag")
        val blob = File(context.filesDir, "vpn-run.bin")
        if (!flag.exists() || !blob.exists()) return null
        return try {
            JSONObject(String(KeyVault.cipher(context).decrypt(blob.readBytes())))
        } catch (_: Throwable) {
            null
        }
    }
}
