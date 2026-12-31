package com.solanvpn.app.vpn

import org.json.JSONArray
import org.json.JSONObject

object XrayConfig {
    fun proxy(
        link: ParsedLink,
        dns: List<String>,
        onlyDomains: List<String> = emptyList(),
        fragment: String = "off",
        blockAds: Boolean = false,
        allowLan: Boolean = false,
        lanPort: Int = DEFAULT_LAN_PORT,
        lanPassword: String = "",
    ): String {
        val outbound = if (link.rawConfig != null && link.rawConfig.trim().startsWith("{")) {
            val obj = JSONObject(link.rawConfig)
            if (obj.has("outbounds")) return ensureTun(obj, dns, onlyDomains, fragment, blockAds, allowLan, lanPort, lanPassword)
            outboundFromRaw(obj)
        } else {
            protocolOutbound(link)
        }
        applyFragment(outbound, fragment)
        return document(outbound, dns, onlyDomains, blockAds, allowLan, lanPort, lanPassword)
    }

    /**
     * Minimal outbound-only Xray config for [CoreBridge.measureOutboundDelay].
     * Uses empty inbounds so it never opens TUN or binds local ports, allowing safe parallel probing.
     */
    fun probe(
        link: ParsedLink,
        dns: List<String>,
        fragment: String = "off",
    ): String {
        if (link.rawConfig != null && link.rawConfig.trim().startsWith("{")) {
            val obj = JSONObject(link.rawConfig)
            if (obj.has("outbounds")) {
                obj.put("inbounds", JSONArray())
                obj.put("log", JSONObject().put("loglevel", "none"))
                val outbounds = obj.optJSONArray("outbounds")
                if (outbounds != null) {
                    for (i in 0 until outbounds.length()) {
                        val ob = outbounds.optJSONObject(i) ?: continue
                        if (ob.optString("tag") == "proxy" || ob.optString("protocol") != "freedom") {
                            applyFragment(ob, fragment)
                        }
                    }
                }
                return obj.toString()
            }
        }
        val outbound = if (link.rawConfig != null && link.rawConfig.trim().startsWith("{")) {
            outboundFromRaw(JSONObject(link.rawConfig))
        } else {
            protocolOutbound(link)
        }
        applyFragment(outbound, fragment)
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "none"))
        root.put("inbounds", JSONArray())
        root.put(
            "outbounds",
            JSONArray()
                .put(outbound.put("tag", "proxy"))
                .put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
                .put(JSONObject().put("protocol", "blackhole").put("tag", "block")),
        )
        val servers = JSONArray()
        dns.filter { it.isNotBlank() }.forEach { address ->
            servers.put(JSONObject().put("address", address).put("detour", "proxy"))
        }
        if (servers.length() == 0) servers.put(JSONObject().put("address", "1.1.1.1").put("detour", "proxy"))
        root.put("dns", JSONObject().put("servers", servers).put("queryStrategy", "UseIPv4"))
        val rules = JSONArray()
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("ip", JSONArray().put("10.0.0.0/8").put("172.16.0.0/12").put("192.168.0.0/16").put("127.0.0.0/8"))
                    .put("outboundTag", "direct"),
            )
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "tcp,udp")
                    .put("outboundTag", "proxy"),
            )
        root.put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        return root.toString()
    }

    fun dnsOnly(servers: List<String>, allowLan: Boolean = false, lanPort: Int = DEFAULT_LAN_PORT, lanPassword: String = ""): String {
        val freedom = JSONObject()
            .put("tag", "proxy")
            .put("protocol", "freedom")
        return document(freedom, servers.ifEmpty { listOf("1.1.1.1") }, emptyList(), false, allowLan, lanPort, lanPassword)
    }

    fun lanListen(allowLan: Boolean): String = if (allowLan) "0.0.0.0" else "127.0.0.1"

    fun cleanLanPort(port: Int): Int = if (port in 1024..65535) port else DEFAULT_LAN_PORT

    const val SOCKS_PORT = 10808
    const val HTTP_PORT = 10809
    const val DEFAULT_LAN_PORT = 8080

    private fun document(proxy: JSONObject, dns: List<String>, onlyDomains: List<String>, blockAds: Boolean, allowLan: Boolean, lanPort: Int, lanPassword: String): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))
        root.put("stats", JSONObject())
        root.put(
            "policy",
            JSONObject().put(
                "system",
                JSONObject().put("statsOutboundUplink", true).put("statsOutboundDownlink", true),
            ),
        )
        val inbounds = JSONArray().put(
            JSONObject()
                .put("tag", "tun")
                .put("protocol", "tun")
                .put("settings", JSONObject().put("name", "xray0").put("MTU", 1500))
                .put(
                    "sniffing",
                    JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls").put("quic")),
                ),
        )
        appendLanInbounds(inbounds, allowLan, lanPort, lanPassword)
        root.put("inbounds", inbounds)
        val outbounds = JSONArray()
            .put(proxy.put("tag", "proxy"))
            .put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
            .put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
            .put(JSONObject().put("protocol", "dns").put("tag", "dns-out"))
        root.put("outbounds", outbounds)
        val servers = JSONArray()
        dns.filter { it.isNotBlank() }.forEach { address ->
            servers.put(JSONObject().put("address", address).put("detour", "proxy"))
        }
        if (servers.length() == 0) servers.put(JSONObject().put("address", "1.1.1.1").put("detour", "proxy"))
        root.put("dns", JSONObject().put("servers", servers).put("queryStrategy", "UseIPv4"))
        val rules = JSONArray()
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", JSONArray().put("tun").put("socks-in").put("http-in").put("mixed-in"))
                .put("port", "53")
                .put("outboundTag", "dns-out"),
        )
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray().put("10.0.0.0/8").put("172.16.0.0/12").put("192.168.0.0/16").put("127.0.0.0/8"))
                .put("outboundTag", "direct"),
        )
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray().put("::/0"))
                .put("outboundTag", "proxy"),
        )
        if (blockAds) {
            val ads = JSONArray()
            AD_DOMAINS.forEach { ads.put("domain:$it") }
            rules.put(JSONObject().put("type", "field").put("domain", ads).put("outboundTag", "block"))
        }
        if (onlyDomains.isNotEmpty()) {
            val domains = JSONArray()
            onlyDomains.forEach { domain ->
                val clean = domain.trim().removePrefix("domain:")
                if (clean.isNotEmpty()) domains.put("domain:$clean")
            }
            rules.put(JSONObject().put("type", "field").put("domain", domains).put("outboundTag", "proxy"))
            rules.put(JSONObject().put("type", "field").put("network", "tcp,udp").put("outboundTag", "direct"))
        } else {
            // Iranian sites (.ir) go out directly: faster for the user and they see an Iranian IP.
            // Placed after the ad-block rule, and never used in sanctioned-sites-only mode.
            rules.put(iranDirectRule())
            rules.put(JSONObject().put("type", "field").put("network", "tcp,udp").put("outboundTag", "proxy"))
        }
        root.put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        return root.toString()
    }

    private fun ensureTun(full: JSONObject, dns: List<String>, onlyDomains: List<String>, fragment: String, blockAds: Boolean, allowLan: Boolean, lanPort: Int, lanPassword: String): String {
        if (!full.has("inbounds")) full.put("inbounds", JSONArray())
        val inbounds = full.getJSONArray("inbounds")
        var hasTun = false
        for (i in 0 until inbounds.length()) {
            if (inbounds.optJSONObject(i)?.optString("protocol") == "tun") hasTun = true
        }
        if (!hasTun) {
            inbounds.put(
                JSONObject().put("tag", "tun").put("protocol", "tun").put("settings", JSONObject().put("MTU", 1500)),
            )
        }
        appendLanInbounds(inbounds, allowLan, lanPort, lanPassword)
        if (!full.has("stats") || full.isNull("stats")) full.put("stats", JSONObject())
        // Raw JSON configs must report traffic too; keep any other existing policy settings.
        val policy = full.optJSONObject("policy") ?: JSONObject()
        val system = policy.optJSONObject("system") ?: JSONObject()
        system.put("statsOutboundUplink", true).put("statsOutboundDownlink", true)
        full.put("policy", policy.put("system", system))
        val servers = JSONArray()
        dns.filter { it.isNotBlank() }.forEach { address ->
            servers.put(JSONObject().put("address", address).put("detour", "proxy"))
        }
        if (servers.length() > 0) {
            full.put("dns", JSONObject().put("servers", servers).put("queryStrategy", "UseIPv4"))
        }
        val outbounds = full.optJSONArray("outbounds")
        if (outbounds != null) {
            for (i in 0 until outbounds.length()) {
                val outbound = outbounds.optJSONObject(i) ?: continue
                if (outbound.optString("tag") == "proxy" || outbound.optString("protocol") != "freedom") {
                    applyFragment(outbound, fragment)
                }
            }
            var hasBlock = false
            for (i in 0 until outbounds.length()) {
                if (outbounds.optJSONObject(i)?.optString("tag") == "block") hasBlock = true
            }
            if (!hasBlock) outbounds.put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
        }
        val routing = full.optJSONObject("routing") ?: JSONObject().put("domainStrategy", "AsIs")
        val rules = if (onlyDomains.isNotEmpty() || blockAds) JSONArray() else (routing.optJSONArray("rules") ?: JSONArray())
        if (onlyDomains.isNotEmpty() || blockAds) {
            if (blockAds) {
                val ads = JSONArray()
                AD_DOMAINS.forEach { ads.put("domain:$it") }
                rules.put(JSONObject().put("type", "field").put("domain", ads).put("outboundTag", "block"))
            }
            if (onlyDomains.isNotEmpty()) {
                val domains = JSONArray()
                onlyDomains.forEach { domain ->
                    val clean = domain.trim().removePrefix("domain:")
                    if (clean.isNotEmpty()) domains.put("domain:$clean")
                }
                rules.put(JSONObject().put("type", "field").put("domain", domains).put("outboundTag", "proxy"))
                rules.put(JSONObject().put("type", "field").put("network", "tcp,udp").put("outboundTag", "direct"))
            } else {
                rules.put(JSONObject().put("type", "field").put("network", "tcp,udp").put("outboundTag", "proxy"))
            }
        }
        val ordered = withIpv6Proxy(rules)
        if (onlyDomains.isEmpty() && outbounds != null) {
            var hasDirect = false
            for (i in 0 until outbounds.length()) {
                if (outbounds.optJSONObject(i)?.optString("tag") == "direct") hasDirect = true
            }
            if (!hasDirect) outbounds.put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
        }
        full.put("routing", routing.put("rules", if (onlyDomains.isEmpty()) withIranDirect(ordered) else ordered))
        return full.toString()
    }

    /** Keeps the IPv6 rule first and any block rules (ads) ahead of the Iran rule. */
    private fun withIranDirect(rules: JSONArray): JSONArray {
        val result = JSONArray()
        var added = false
        for (index in 0 until rules.length()) {
            val rule = rules.getJSONObject(index)
            val keepFirst = index == 0 || rule.optString("outboundTag") == "block"
            if (!added && !keepFirst) {
                result.put(iranDirectRule())
                added = true
            }
            result.put(rule)
        }
        if (!added) result.put(iranDirectRule())
        return result
    }

    private fun withIpv6Proxy(rules: JSONArray): JSONArray {
        val ordered = JSONArray()
        ordered.put(JSONObject().put("type", "field").put("ip", JSONArray().put("::/0")).put("outboundTag", "proxy"))
        for (index in 0 until rules.length()) {
            val rule = rules.optJSONObject(index) ?: continue
            val ips = rule.optJSONArray("ip")
            val onlyIpv6 = ips != null && ips.length() == 1 && ips.optString(0) == "::/0"
            if (!onlyIpv6) ordered.put(rule)
        }
        return ordered
    }

    private fun appendLanInbounds(inbounds: JSONArray, allowLan: Boolean, lanPort: Int, lanPassword: String) {
        val listen = lanListen(allowLan)
        val port = cleanLanPort(lanPort)
        if (port != SOCKS_PORT) {
            upsertInbound(
                inbounds,
                "socks-in",
                JSONObject()
                    .put("tag", "socks-in")
                    .put("listen", "127.0.0.1")
                    .put("port", SOCKS_PORT)
                    .put("protocol", "socks")
                    .put("settings", JSONObject().put("udp", true).put("auth", "noauth"))
                    .put(
                        "sniffing",
                        JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls").put("quic")),
                    ),
            )
        }
        if (port != HTTP_PORT) {
            upsertInbound(
                inbounds,
                "http-in",
                JSONObject()
                    .put("tag", "http-in")
                    .put("listen", "127.0.0.1")
                    .put("port", HTTP_PORT)
                    .put("protocol", "http")
                    .put(
                        "sniffing",
                        JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls")),
                    ),
            )
        }
        // Xray maps protocol "mixed" onto the SOCKS inbound, which also accepts HTTP on the same port.
        upsertInbound(
            inbounds,
            "mixed-in",
            JSONObject()
                .put("tag", "mixed-in")
                .put("listen", listen)
                .put("port", port)
                .put("protocol", "mixed")
                .put("settings", mixedSettings(allowLan, lanPort, lanPassword))
                .put(
                    "sniffing",
                    JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls").put("quic")),
                ),
        )
    }

    /**
     * Password auth only on the shared LAN/hotspot inbound, and only while it is shared.
     * socks-in (10808) and http-in (10809) stay on 127.0.0.1 without auth for the app itself.
     * If the shared port is 10808 or 10809 the shared inbound replaces that internal one,
     * so auth is not applied there (LanAuth.forConfig already returns "").
     */
    private fun mixedSettings(allowLan: Boolean, lanPort: Int, password: String): JSONObject {
        val settings = JSONObject().put("udp", true)
        if (!allowLan || password.isEmpty() || LanAuth.isInternalPort(lanPort)) return settings.put("auth", "noauth")
        val account = JSONObject().put("user", LanAuth.USER).put("pass", password)
        return settings.put("auth", "password").put("accounts", JSONArray().put(account))
    }

    // Domain list instead of geosite:category-ir / geoip:ir, so routing never depends on
    // the geo data files being loadable. "domain:ir" matches ir and every *.ir name.
    private val IRAN_DOMAINS = listOf("domain:ir", "domain:xn--mgba3a4f16a")

    private fun iranDirectRule(): JSONObject {
        val domains = JSONArray()
        IRAN_DOMAINS.forEach { domains.put(it) }
        return JSONObject().put("type", "field").put("domain", domains).put("outboundTag", "direct")
    }

    private fun upsertInbound(inbounds: JSONArray, tag: String, inbound: JSONObject) {
        for (i in 0 until inbounds.length()) {
            val current = inbounds.optJSONObject(i) ?: continue
            if (current.optString("tag") == tag || current.optString("protocol") == inbound.optString("protocol") && current.optInt("port") == inbound.optInt("port")) {
                inbounds.put(i, inbound)
                return
            }
        }
        inbounds.put(inbound)
    }

    fun fragmentSpec(level: String): Pair<String, String>? = when (level) {
        "mild" -> "100-200" to "10-20"
        "strong" -> "50-100" to "5-10"
        "very" -> "10-30" to "1-5"
        else -> null
    }

    private fun applyFragment(outbound: JSONObject, level: String) {
        val spec = fragmentSpec(level) ?: return
        val stream = outbound.optJSONObject("streamSettings") ?: JSONObject().also { outbound.put("streamSettings", it) }
        val sockopt = stream.optJSONObject("sockopt") ?: JSONObject()
        sockopt.put(
            "fragment",
            JSONObject().put("packets", "tlshello").put("length", spec.first).put("interval", spec.second),
        )
        stream.put("sockopt", sockopt)
    }

    private val AD_DOMAINS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adnxs.com",
        "adsrvr.org",
        "advertising.com",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "moatads.com",
        "adcolony.com",
        "applovin.com",
        "unityads.unity3d.com",
        "chartboost.com",
        "facebook.net",
        "ads.yahoo.com",
        "admob.com",
    )

    private fun outboundFromRaw(obj: JSONObject): JSONObject {
        obj.put("tag", "proxy")
        return obj
    }

    private fun protocolOutbound(link: ParsedLink): JSONObject {
        val settings = if (link.protocol == "shadowsocks") {
            val server = JSONObject()
                .put("address", link.host)
                .put("port", link.port)
                .put("method", link.method?.ifBlank { null } ?: "aes-256-gcm")
                .put("password", link.user)
                .put("level", 8)
                .put("uot", false)
            JSONObject().put("servers", JSONArray().put(server))
        } else {
            val base = JSONObject().put("address", link.host).put("port", link.port).put("level", 8)
            when (link.protocol) {
                "vless" -> {
                    base.put("id", link.user).put("encryption", link.method ?: "none")
                    if (!link.flow.isNullOrBlank() && link.network != "xhttp") base.put("flow", link.flow)
                }
                "vmess" -> base.put("id", link.user).put("security", link.method ?: "auto")
                "trojan" -> {
                    base.put("password", link.user)
                    if (!link.flow.isNullOrBlank()) base.put("flow", link.flow)
                }
                else -> base.put("password", link.user)
            }
            base
        }
        val outbound = JSONObject().put("protocol", link.protocol).put("settings", settings).put("tag", "proxy")
        outbound.put("streamSettings", stream(link))
        outbound.put("mux", JSONObject().put("enabled", false))
        return outbound
    }

    private fun stream(link: ParsedLink): JSONObject {
        val stream = JSONObject().put("network", link.network.ifBlank { "tcp" })
        when (link.network) {
            "ws" -> stream.put(
                "wsSettings",
                JSONObject().put("path", link.path ?: "/").put("host", link.hostHeader.orEmpty()),
            )
            "grpc" -> stream.put(
                "grpcSettings",
                JSONObject()
                    .put("serviceName", link.serviceName.orEmpty())
                    .put("multiMode", link.grpcMode == "multi")
                    .put("authority", link.hostHeader.orEmpty()),
            )
            "xhttp" -> {
                val xhttp = JSONObject().put("path", link.path ?: "/").put("host", link.hostHeader.orEmpty())
                if (!link.xhttpMode.isNullOrBlank()) xhttp.put("mode", link.xhttpMode)
                if (!link.xhttpExtra.isNullOrBlank()) {
                    try {
                        xhttp.put("extra", JSONObject(link.xhttpExtra))
                    } catch (_: Throwable) {
                    }
                }
                stream.put("xhttpSettings", xhttp)
            }
            "h2" -> stream.put(
                "httpSettings",
                JSONObject().put("path", link.path ?: "/").put("host", JSONArray().put(link.hostHeader ?: link.host)),
            )
            "tcp" -> if (link.headerType == "http") {
                stream.put(
                    "tcpSettings",
                    JSONObject().put(
                        "header",
                        JSONObject().put("type", "http").put(
                            "request",
                            JSONObject().put("path", JSONArray().put(link.path ?: "/")),
                        ),
                    ),
                )
            }
        }
        if (link.security == "tls" || link.security == "reality") {
            val tls = JSONObject().put("allowInsecure", link.insecure)
            val sni = link.sni?.ifBlank { null } ?: link.host.takeIf { it.any { ch -> ch.isLetter() } }
            if (!sni.isNullOrBlank()) tls.put("serverName", sni)
            if (!link.fingerprint.isNullOrBlank()) tls.put("fingerprint", link.fingerprint)
            if (!link.alpn.isNullOrBlank()) {
                val alpn = JSONArray()
                link.alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { alpn.put(it) }
                if (alpn.length() > 0) tls.put("alpn", alpn)
            }
            if (link.security == "reality") {
                if (!link.publicKey.isNullOrBlank()) tls.put("publicKey", link.publicKey)
                if (!link.shortId.isNullOrBlank()) tls.put("shortId", link.shortId)
                if (!link.spiderX.isNullOrBlank()) tls.put("spiderX", link.spiderX)
                stream.put("security", "reality").put("realitySettings", tls)
            } else {
                stream.put("security", "tls").put("tlsSettings", tls)
            }
        }
        return stream
    }
}
