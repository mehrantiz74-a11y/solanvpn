package com.solanvpn.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class SolanApi(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    fun fetchAppUpdate(base: String): AppUpdateInfo {
        val json = call(base, "/api/app-update", "GET", null, null)
        return AppUpdateInfo(
            versionCode = json.optInt("version_code", 0),
            versionName = json.optString("version_name").trim(),
            downloadUrl = json.optString("download_url").trim(),
            changelogFa = json.optString("changelog_fa").trim(),
            force = json.optBoolean("force", false),
        )
    }

    fun health(base: String): Boolean = try {
        call(base, "/api/v1/health", "GET", null, null).optBoolean("ok")
    } catch (_: Throwable) {
        false
    }

    fun bootstrap(base: String): Bootstrap {
        val json = call(base, "/api/v1/bootstrap", "GET", null, null)
        return Bootstrap(
            brand = json.optString("brand", "SolanVPN"),
            guestEnabled = json.optBoolean("guest_enabled"),
            purchaseUrl = json.optString("purchase_url"),
            supportUrl = json.optString("support_url"),
            whatsappUrl = json.optString("support_whatsapp_url"),
            telegramUrl = json.optString("support_telegram_url"),
            instagramUrl = json.optString("support_instagram_url"),
            resellerUrl = json.optString("reseller_url"),
            dns = DnsCatalog.parse(json.optJSONArray("dns")),
        )
    }

    fun login(base: String, username: String, password: String, deviceId: String, model: String, referral: String, osVersion: String = "", appVersion: String = ""): AuthResult =
        auth(base, "/api/v1/auth/login", deviceBody(deviceId, model, osVersion, appVersion).put("username", username).put("password", password).put("referral_code", referral))

    fun loginKey(base: String, key: String, deviceId: String, model: String, referral: String, osVersion: String = "", appVersion: String = ""): AuthResult =
        auth(base, "/api/v1/auth/key", deviceBody(deviceId, model, osVersion, appVersion).put("subscription_key", key).put("referral_code", referral))

    fun loginLink(base: String, code: String, deviceId: String, model: String, osVersion: String = "", appVersion: String = ""): AuthResult =
        auth(base, "/api/v1/auth/link", deviceBody(deviceId, model, osVersion, appVersion).put("code", code))

    fun loginGuest(base: String, deviceId: String, model: String, referral: String, osVersion: String = "", appVersion: String = ""): AuthResult =
        auth(base, "/api/v1/auth/guest", deviceBody(deviceId, model, osVersion, appVersion).put("referral_code", referral))

    fun account(base: String, token: String): Account = accountOf(call(base, "/api/v1/account", "GET", token, null))

    fun servers(base: String, token: String): List<ServerNode> {
        val array = call(base, "/api/v1/servers", "GET", token, null).optJSONArray("servers") ?: JSONArray()
        return (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ServerNode(
                id = row.optLong("id"),
                name = row.optString("name"),
                countryCode = row.optString("country_code"),
                countryName = row.optString("country_name"),
                operatorTag = row.optString("operator_tag"),
                dedicated = row.optBoolean("is_dedicated"),
                ai = row.optBoolean("is_ai"),
                recommended = row.optBoolean("is_recommended"),
                configUri = row.optString("config_uri"),
                host = row.optString("host"),
                port = row.optInt("port"),
                maskedIp = row.optString("masked_ip"),
                protocol = row.optString("protocol"),
            )
        }
    }

    fun devices(base: String, token: String): List<DeviceRow> {
        val array = call(base, "/api/v1/account/devices", "GET", token, null).optJSONArray("devices") ?: JSONArray()
        return (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            DeviceRow(
                id = row.optLong("id"),
                deviceId = row.optString("device_id"),
                model = row.optString("device_model"),
                usedMb = row.optDouble("used_mb"),
                active = row.optBoolean("is_active"),
                lastSeen = row.optString("last_seen"),
                osVersion = row.optString("os_version"),
                appVersion = row.optString("app_version"),
                usedBytes = row.optLong("used_bytes"),
                primary = row.optBoolean("is_primary"),
            )
        }
    }

    fun heartbeat(base: String, token: String, deviceId: String, model: String, up: Long, down: Long, osVersion: String = "", appVersion: String = "", trafficResetEpoch: Long = 0L): HeartbeatResult {
        val body = JSONObject()
            .put("device_id", deviceId)
            .put("device_model", model)
            .put("os_version", osVersion)
            .put("app_version", appVersion)
            .put("upload_bytes", up)
            .put("download_bytes", down)
            .put("traffic_reset_epoch", trafficResetEpoch)
        val json = call(base, "/api/v1/devices/heartbeat", "POST", token, body)
        val account = accountOf(json.optJSONObject("account") ?: JSONObject())
        val epoch = if (json.has("traffic_reset_epoch")) json.optLong("traffic_reset_epoch") else account.trafficResetEpoch
        return HeartbeatResult(
            account = account.copy(trafficResetEpoch = epoch),
            disconnect = json.optBoolean("disconnect"),
            trafficResetEpoch = epoch,
        )
    }

    fun revokeDevice(base: String, token: String, deviceRowId: Long) {
        call(base, "/api/v1/account/devices/$deviceRowId/revoke", "POST", token, JSONObject())
    }

    fun unblockDevice(base: String, token: String, deviceRowId: Long) {
        call(base, "/api/v1/account/devices/$deviceRowId/unblock", "POST", token, JSONObject())
    }

    fun linkCode(base: String, token: String): String =
        call(base, "/api/v1/account/device-code", "POST", token, JSONObject()).optString("code")

    fun logout(base: String, token: String) {
        call(base, "/api/v1/auth/logout", "POST", token, JSONObject())
    }

    fun requestReseller(base: String, token: String, model: String) {
        call(base, "/api/v1/reseller-requests", "POST", token, JSONObject().put("device_model", model).put("note", "درخواست نمایندگی از اپ"))
    }

    fun news(base: String, token: String, sinceId: Long): Pair<Int, List<NewsItem>> {
        val json = call(base, "/api/v1/news?since_id=$sinceId", "GET", token, null)
        val array = json.optJSONArray("items") ?: JSONArray()
        val items = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            NewsItem(row.optLong("id"), row.optString("title"), row.optString("body"), row.optBoolean("is_special"), row.optString("jalali_date"))
        }
        return json.optInt("unread_count") to items
    }

    fun faq(base: String, token: String): List<FaqItem> {
        val array = call(base, "/api/v1/faq", "GET", token, null).optJSONArray("items") ?: JSONArray()
        return (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            FaqItem(row.optLong("id"), row.optString("question"), row.optString("answer"))
        }
    }

    fun dns(base: String, token: String = ""): List<DnsPreset> {
        val json = runCatching { call(base, "/api/v1/dns", "GET", token.ifBlank { null }, null) }
            .getOrElse { call(base, "/api/v1/dns/presets", "GET", token.ifBlank { null }, null) }
        return DnsCatalog.parse(json.optJSONArray("presets"))
    }

    fun sites(base: String, token: String): List<RoutedSite> {
        val array = call(base, "/api/v1/routes/sites", "GET", token, null).optJSONArray("sites") ?: JSONArray()
        return (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            RoutedSite(row.optLong("id"), row.optString("title"), row.optString("domain"))
        }
    }

    fun tickets(base: String, token: String): List<Ticket> {
        val array = call(base, "/api/v1/support/tickets", "GET", token, null).optJSONArray("tickets") ?: JSONArray()
        return (0 until array.length()).map { ticketOf(array.getJSONObject(it)) }
    }

    fun openTicket(base: String, token: String, topic: String, body: String): Ticket =
        ticketOf(call(base, "/api/v1/support/tickets", "POST", token, JSONObject().put("topic", topic).put("body", body)))

    fun pushToken(base: String, token: String, pushToken: String) {
        call(base, "/api/v1/devices/push-token", "POST", token, JSONObject().put("token", pushToken).put("provider", "fcm"))
    }

    fun streamAnnouncements(base: String, token: String, alive: () -> Boolean, onItem: (NewsItem) -> Unit) {
        try {
            streamPath(base, token, "/api/v1/announcements/stream", alive, onItem)
        } catch (error: ApiException) {
            if (error.status != 404) throw error
            streamPath(base, token, "/api/v1/notifications/stream", alive, onItem)
        }
    }

    fun streamNotifications(base: String, token: String, alive: () -> Boolean, onItem: (NewsItem) -> Unit) {
        streamAnnouncements(base, token, alive, onItem)
    }

    private fun streamPath(base: String, token: String, path: String, alive: () -> Boolean, onItem: (NewsItem) -> Unit) {
        val root = base.trim().trimEnd('/')
        val request = Request.Builder()
            .url("$root$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .build()
        val client = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, "اعلان زنده وصل نشد")
            val source = response.body?.source() ?: return
            var event = ""
            while (alive() && !source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.startsWith("data:") && event == "announcement" -> {
                        val json = JSONObject(line.removePrefix("data:").trim())
                        onItem(
                            NewsItem(
                                json.optLong("id"),
                                json.optString("title"),
                                json.optString("body"),
                                json.optBoolean("is_special"),
                                json.optString("jalali_date"),
                            ),
                        )
                        event = ""
                    }
                    line.isBlank() -> event = ""
                }
            }
        }
    }

    fun submitReport(
        base: String,
        reportType: String,
        summary: String,
        logs: String,
        deviceModel: String,
        androidVersion: String,
        appVersion: String,
        username: String,
    ) {
        call(
            base,
            "/api/v1/reports",
            "POST",
            null,
            JSONObject()
                .put("report_type", reportType)
                .put("summary", summary)
                .put("logs", logs)
                .put("device_model", deviceModel)
                .put("android_version", androidVersion)
                .put("app_version", appVersion)
                .put("username", username),
        )
    }

    fun applyReferral(base: String, token: String, code: String): Account =
        accountOf(call(base, "/api/v1/account/referral", "POST", token, JSONObject().put("code", code)))

    fun replyTicket(base: String, token: String, id: Long, body: String): Ticket =
        ticketOf(call(base, "/api/v1/support/tickets/$id/messages", "POST", token, JSONObject().put("body", body)))

    private fun deviceBody(deviceId: String, model: String, osVersion: String, appVersion: String) = JSONObject()
        .put("device_id", deviceId)
        .put("device_fingerprint", deviceId)
        .put("device_model", model)
        .put("os_version", osVersion)
        .put("app_version", appVersion)

    private fun auth(base: String, path: String, body: JSONObject): AuthResult {
        val json = call(base, path, "POST", null, body)
        return AuthResult(json.optString("access_token"), accountOf(json.optJSONObject("account") ?: JSONObject()))
    }

    private fun accountOf(json: JSONObject) = Account(
        username = json.optString("username"),
        status = json.optString("status"),
        isActive = json.optBoolean("is_active"),
        expiresAt = json.optString("expires_at"),
        remainingDays = json.optInt("remaining_days"),
        remainingSeconds = json.optLong("remaining_seconds"),
        trafficLimitGb = if (json.isNull("traffic_limit_gb")) null else json.optDouble("traffic_limit_gb"),
        trafficUsedGb = json.optDouble("traffic_used_gb"),
        unlimited = json.optBoolean("is_unlimited"),
        remainingLabel = json.optString("remaining_label"),
        maskedIp = json.optString("masked_ip"),
        maxDevices = json.optInt("max_devices"),
        isGuest = json.optBoolean("is_guest"),
        subscriptionKey = json.optString("subscription_key"),
        referralCode = json.optString("referral_code"),
        referred = json.optBoolean("referred"),
        usedBytes = json.optLong("used_bytes"),
        trafficLimitBytes = if (json.isNull("traffic_limit_bytes")) null else json.optLong("traffic_limit_bytes"),
        trafficResetEpoch = json.optLong("traffic_reset_epoch"),
        createdAt = json.optString("created_at"),
    )

    private fun ticketOf(json: JSONObject): Ticket {
        val messages = json.optJSONArray("messages") ?: JSONArray()
        return Ticket(
            id = json.optLong("id"),
            topic = json.optString("topic"),
            status = json.optString("status"),
            messages = (0 until messages.length()).map { index ->
                val row = messages.getJSONObject(index)
                TicketMessage(row.optLong("id"), row.optString("sender"), row.optString("body"), row.optString("created_at"))
            },
        )
    }

    private fun call(base: String, path: String, method: String, token: String?, body: JSONObject?): JSONObject {
        val root = base.trim().trimEnd('/')
        if (!root.startsWith("http://") && !root.startsWith("https://")) {
            throw ApiException(0, "آدرس سرور را کامل وارد کنید")
        }
        val builder = Request.Builder().url(root + path)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        if (method == "GET") builder.get() else builder.method(method, (body ?: JSONObject()).toString().toRequestBody(JSON))
        val response = try {
            http.newCall(builder.build()).execute()
        } catch (error: Throwable) {
            throw ApiException(0, "ارتباط با سرور برقرار نشد")
        }
        response.use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = try {
                if (text.startsWith("{")) JSONObject(text) else JSONObject()
            } catch (_: Throwable) {
                JSONObject()
            }
            if (!resp.isSuccessful) {
                throw ApiException(resp.code, json.optString("detail").ifBlank { "خطای سرور" })
            }
            return json
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
