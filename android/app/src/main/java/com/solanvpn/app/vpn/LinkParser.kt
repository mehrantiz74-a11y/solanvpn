package com.solanvpn.app.vpn

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

data class ParsedLink(
    val protocol: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val method: String?,
    val network: String,
    val security: String?,
    val sni: String?,
    val fingerprint: String?,
    val alpn: String?,
    val publicKey: String?,
    val shortId: String?,
    val spiderX: String?,
    val flow: String?,
    val path: String?,
    val hostHeader: String?,
    val headerType: String?,
    val serviceName: String?,
    val grpcMode: String?,
    val xhttpMode: String?,
    val xhttpExtra: String?,
    val insecure: Boolean,
    val rawConfig: String? = null,
    val uri: String,
)

object LinkParser {
    fun parse(line: String?): ParsedLink? {
        val raw = line?.trim().orEmpty()
        if (raw.isEmpty() || raw.startsWith("#")) return null
        return try {
            when {
                raw.startsWith("vless://", true) -> parseStandard(raw, "vless")
                raw.startsWith("trojan://", true) -> parseStandard(raw, "trojan")
                raw.startsWith("vmess://", true) -> parseVmess(raw)
                raw.startsWith("ss://", true) -> parseShadowsocks(raw)
                raw.startsWith("{") -> parseJson(raw)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun parseSubscription(text: String): List<ParsedLink> {
        val raw = explode(text)
        return raw.mapNotNull { parse(it) }
    }

    private fun explode(text: String): List<String> {
        var body = text.trim().removePrefix("\uFEFF")
        if (!body.contains("://")) {
            decodeLoose(body)?.let { decoded ->
                if (decoded.contains("://")) body = decoded
            }
        }
        return body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
    }

    private fun parseStandard(uri: String, protocol: String): ParsedLink? {
        val parsed = URI(uri.replace(" ", "%20"))
        val host = parsed.host?.trim('[', ']').orEmpty()
        val port = parsed.port
        if (host.isEmpty() || port <= 0) return null
        val query = queryMap(parsed.rawQuery)
        val network = normalizeNetwork(query["type"])
        val security = normalizeSecurity(query["security"] ?: if (protocol == "trojan") "tls" else null)
        return ParsedLink(
            protocol = protocol,
            name = decode(parsed.fragment).ifBlank { host },
            host = host,
            port = port,
            user = decode(parsed.userInfo),
            method = query["encryption"] ?: if (protocol == "vless") "none" else null,
            network = network,
            security = security,
            sni = query["sni"],
            fingerprint = query["fp"],
            alpn = query["alpn"],
            publicKey = query["pbk"],
            shortId = query["sid"],
            spiderX = query["spx"],
            flow = query["flow"],
            path = query["path"],
            hostHeader = query["host"],
            headerType = query["headerType"],
            serviceName = query["serviceName"],
            grpcMode = if (network == "grpc") query["mode"] else null,
            xhttpMode = if (network == "xhttp") query["mode"] else null,
            xhttpExtra = query["extra"],
            insecure = query["insecure"] == "1" || query["allowInsecure"] == "1",
            uri = uri.trim(),
        )
    }

    private fun parseVmess(uri: String): ParsedLink? {
        val json = decodeLoose(uri.substring(8)) ?: return null
        val obj = JSONObject(json)
        val host = obj.optString("add")
        val port = obj.optString("port").toIntOrNull() ?: obj.optInt("port")
        if (host.isBlank() || port <= 0) return null
        val network = normalizeNetwork(obj.optString("net"))
        val tls = obj.optString("tls")
        return ParsedLink(
            protocol = "vmess",
            name = obj.optString("ps").ifBlank { host },
            host = host,
            port = port,
            user = obj.optString("id"),
            method = obj.optString("scy").ifBlank { "auto" },
            network = network,
            security = normalizeSecurity(tls),
            sni = obj.optString("sni").ifBlank { null },
            fingerprint = obj.optString("fp").ifBlank { null },
            alpn = obj.optString("alpn").ifBlank { null },
            publicKey = null,
            shortId = null,
            spiderX = null,
            flow = null,
            path = obj.optString("path").ifBlank { null },
            hostHeader = obj.optString("host").ifBlank { null },
            headerType = obj.optString("type").ifBlank { null },
            serviceName = obj.optString("path").ifBlank { null },
            grpcMode = obj.optString("type").ifBlank { null },
            xhttpMode = if (network == "xhttp") obj.optString("type").ifBlank { "auto" } else null,
            xhttpExtra = null,
            insecure = obj.optString("allowInsecure") == "1",
            uri = uri.trim(),
        )
    }

    private fun parseShadowsocks(uri: String): ParsedLink? {
        var body = uri.substring(5)
        var name = ""
        val hash = body.lastIndexOf('#')
        if (hash >= 0) {
            name = decode(body.substring(hash + 1))
            body = body.substring(0, hash)
        }
        val userAndHost = if ('@' in body) {
            val user = body.substringBeforeLast('@')
            val host = body.substringAfterLast('@')
            val decodedUser = if (':' in user) decode(user) else (decodeLoose(user) ?: decode(user))
            decodedUser to host
        } else {
            val decoded = decodeLoose(body) ?: return null
            if ('@' !in decoded) return null
            decoded.substringBeforeLast('@') to decoded.substringAfterLast('@')
        }
        if (':' !in userAndHost.first) return null
        val method = userAndHost.first.substringBefore(':')
        val password = userAndHost.first.substringAfter(':')
        val hostPart = userAndHost.second
        val host: String
        val port: Int
        if (hostPart.startsWith("[")) {
            val end = hostPart.indexOf(']')
            if (end < 0) return null
            host = hostPart.substring(1, end)
            port = hostPart.substring(end + 2).toIntOrNull() ?: return null
        } else {
            host = hostPart.substringBeforeLast(':')
            port = hostPart.substringAfterLast(':').toIntOrNull() ?: return null
        }
        if (host.isBlank() || port <= 0) return null
        return ParsedLink(
            protocol = "shadowsocks",
            name = name.ifBlank { host },
            host = host,
            port = port,
            user = password,
            method = method,
            network = "tcp",
            security = null,
            sni = null,
            fingerprint = null,
            alpn = null,
            publicKey = null,
            shortId = null,
            spiderX = null,
            flow = null,
            path = null,
            hostHeader = null,
            headerType = null,
            serviceName = null,
            grpcMode = null,
            xhttpMode = null,
            xhttpExtra = null,
            insecure = false,
            uri = uri.trim(),
        )
    }

    private fun parseJson(raw: String): ParsedLink? {
        val obj = JSONObject(raw)
        val outbound = if (obj.has("outbounds")) obj.getJSONArray("outbounds").optJSONObject(0) else obj
        val settings = outbound?.optJSONObject("settings")
        val host = settings?.optString("address").orEmpty().ifBlank { outbound?.optString("address").orEmpty() }
        val port = settings?.optInt("port") ?: outbound?.optInt("port") ?: 0
        if (host.isBlank() || port <= 0) return null
        return ParsedLink(
            protocol = outbound?.optString("protocol").orEmpty().ifBlank { "json" },
            name = obj.optString("remarks").ifBlank { host },
            host = host,
            port = port,
            user = settings?.optString("id").orEmpty().ifBlank { settings?.optString("password").orEmpty() },
            method = settings?.optString("method")?.ifBlank { null },
            network = "tcp",
            security = null,
            sni = null,
            fingerprint = null,
            alpn = null,
            publicKey = null,
            shortId = null,
            spiderX = null,
            flow = settings?.optString("flow")?.ifBlank { null },
            path = null,
            hostHeader = null,
            headerType = null,
            serviceName = null,
            grpcMode = null,
            xhttpMode = null,
            xhttpExtra = null,
            insecure = false,
            rawConfig = raw,
            uri = raw,
        )
    }

    private fun normalizeNetwork(value: String?): String {
        val net = value?.lowercase()?.ifBlank { null } ?: "tcp"
        return when (net) {
            "splithttp", "xhttp" -> "xhttp"
            "ws", "grpc", "h2", "http", "tcp", "kcp", "httpupgrade" -> if (net == "http") "h2" else net
            else -> net
        }
    }

    private fun normalizeSecurity(value: String?): String? {
        val security = value?.lowercase()?.trim().orEmpty()
        return when (security) {
            "", "none", "0" -> null
            "tls", "reality" -> security
            else -> null
        }
    }

    private fun queryMap(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split('&').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else decode(part.substring(0, idx)) to decode(part.substring(idx + 1))
        }.toMap()
    }

    private fun decode(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8)
        } catch (_: Throwable) {
            value
        }
    }

    private fun decodeLoose(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return try {
            val padded = value.trim().replace('-', '+').replace('_', '/')
            val text = padded + "=".repeat((4 - padded.length % 4) % 4)
            String(Base64.getDecoder().decode(text), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }
}
