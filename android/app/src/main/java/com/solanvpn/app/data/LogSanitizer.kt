package com.solanvpn.app.data

object LogSanitizer {
    private val uri = Regex("""(?i)\b(?:vless|vmess|trojan|ss|shadowsocks)://\S+""")
    private val uuid = Regex("""(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b""")
    private val bearer = Regex("""(?i)\bBearer\s+[A-Za-z0-9._\-]+""")
    private val secret = Regex("""(?i)\b(password|passwd|token|secret|authorization|config_uri|subscription_key)\s*[:=]\s*\S+""")
    private val subscription = Regex("""(?i)\bSLN-[A-Z0-9\-]{6,}\b""")
    private val jwt = Regex("""\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\b""")

    fun sanitize(value: String, limit: Int = 20000): String {
        var text = value
        text = uri.replace(text, "[لینک پنهان]")
        text = uuid.replace(text, "[شناسه پنهان]")
        text = bearer.replace(text, "Bearer [پنهان]")
        text = secret.replace(text) { match -> "${match.groupValues[1]}=[پنهان]" }
        text = subscription.replace(text, "[کلید پنهان]")
        text = jwt.replace(text, "[نشست پنهان]")
        return if (text.length <= limit) text else text.take(limit)
    }
}
