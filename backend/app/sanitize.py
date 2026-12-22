"""Strip secrets and config links from user-submitted reports."""

from __future__ import annotations

import re

_URI = re.compile(r"(?i)\b(?:vless|vmess|trojan|ss|shadowsocks)://\S+")
_UUID = re.compile(r"(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b")
_BEARER = re.compile(r"(?i)\bBearer\s+[A-Za-z0-9._\-]+")
_SECRET = re.compile(r"(?i)\b(password|passwd|token|secret|authorization|config_uri|subscription_key)\s*[:=]\s*\S+")


def sanitize_report_text(value: str, limit: int = 20000) -> str:
    text = value or ""
    text = _URI.sub("[لینک پنهان]", text)
    text = _UUID.sub("[شناسه پنهان]", text)
    text = _BEARER.sub("Bearer [پنهان]", text)
    text = _SECRET.sub(lambda match: f"{match.group(1)}=[پنهان]", text)
    return text[:limit]
