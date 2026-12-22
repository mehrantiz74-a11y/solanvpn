"""Subscription and proxy URI parsing for VLESS, VMess, Trojan and Shadowsocks."""

from __future__ import annotations

import base64
import hashlib
import json
import re
from dataclasses import dataclass
from urllib.parse import unquote, urlsplit

COUNTRIES: dict[str, str] = {
    "FI": "فنلاند",
    "US": "آمریکا",
    "DE": "آلمان",
    "NL": "هلند",
    "FR": "فرانسه",
    "GB": "انگلستان",
    "UK": "انگلستان",
    "TR": "ترکیه",
    "SE": "سوئد",
    "NO": "نروژ",
    "CA": "کانادا",
    "JP": "ژاپن",
    "SG": "سنگاپور",
    "AE": "امارات",
    "RU": "روسیه",
    "IR": "ایران",
    "AM": "ارمنستان",
    "AT": "اتریش",
    "CH": "سوئیس",
    "PL": "لهستان",
    "HK": "هنگ‌کنگ",
    "KR": "کره",
    "AU": "استرالیا",
    "IT": "ایتالیا",
    "ES": "اسپانیا",
    "UA": "اوکراین",
    "KZ": "قزاقستان",
    "AZ": "آذربایجان",
    "RO": "رومانی",
    "BG": "بلغارستان",
    "IN": "هند",
}

OPERATORS = ("ایرانسل", "همراه اول", "رایتل", "مخابرات")
_IPV4 = re.compile(r"^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$")


@dataclass
class ParsedLink:
    protocol: str
    name: str
    host: str
    port: int
    country_code: str
    country_name: str
    operator_tag: str
    is_dedicated: bool
    uri: str
    masked_ip: str

    @property
    def fingerprint(self) -> str:
        return hashlib.sha256(self.uri.strip().encode("utf-8")).hexdigest()


def b64decode_loose(value: str) -> bytes:
    text = value.strip().replace("-", "+").replace("_", "/")
    text += "=" * ((4 - len(text) % 4) % 4)
    return base64.b64decode(text)


def query_map(query: str) -> dict[str, str]:
    out: dict[str, str] = {}
    if not query:
        return out
    for part in query.split("&"):
        if "=" not in part:
            continue
        key, raw = part.split("=", 1)
        out[unquote(key)] = unquote(raw)
    return out


def flag_code(text: str) -> str | None:
    letters: list[str] = []
    for ch in text:
        code = ord(ch)
        if 0x1F1E6 <= code <= 0x1F1FF:
            letters.append(chr(code - 0x1F1E6 + ord("A")))
            if len(letters) == 2:
                return "".join(letters)
        else:
            letters.clear()
    return None


def mask_host(host: str) -> str:
    match = _IPV4.match(host.strip())
    if match:
        return f"{match.group(1)}.**.**.{match.group(4)}"
    digest = hashlib.sha256(host.encode("utf-8")).digest()
    return f"{digest[0] % 200 + 11}.**.**.{digest[1] % 200 + 11}"


def normalize_masked_ip(value: str, fallback_seed: str = "") -> str:
    text = (value or "").strip()
    match = _IPV4.match(text)
    if match:
        return f"{match.group(1)}.**.**.{match.group(4)}"
    if "**" in text and text:
        return text
    if text:
        return text
    return mask_host(fallback_seed or "solanvpn")


def _meta(name: str, query: dict[str, str]) -> tuple[str, str, str, bool]:
    code = (flag_code(name) or query.get("country") or "UN").upper()
    if code == "UK":
        code = "GB"
    if code not in COUNTRIES and code != "UN":
        # Keep unknown 2-letter codes, otherwise fall back.
        if not re.fullmatch(r"[A-Z]{2}", code):
            code = "UN"
    country_name = COUNTRIES.get(code, code if code != "UN" else "نامشخص")
    operator = ""
    for tag in OPERATORS:
        if tag in name:
            operator = tag
            break
    dedicated = "اختصاصی" in name or query.get("dedicated") in {"1", "true"}
    return code, country_name, operator, dedicated


def _display_name(name: str, host: str) -> str:
    cleaned = unquote(name or "").strip()
    return cleaned or host


def protocol_of(uri: str) -> str:
    text = uri.strip().lower()
    if text.startswith("vless://"):
        return "vless"
    if text.startswith("vmess://"):
        return "vmess"
    if text.startswith("trojan://"):
        return "trojan"
    if text.startswith("ss://"):
        return "shadowsocks"
    if text.startswith("{"):
        return "json"
    return "unknown"


def parse_line(line: str) -> ParsedLink | None:
    raw = line.strip()
    if not raw or raw.startswith("#") or raw.startswith("//"):
        return None
    lower = raw.lower()
    if lower.startswith("vless://") or lower.startswith("trojan://"):
        return _parse_standard(raw)
    if lower.startswith("vmess://"):
        return _parse_vmess(raw)
    if lower.startswith("ss://"):
        return _parse_ss(raw)
    if raw.startswith("{"):
        return _parse_json(raw)
    return None


def _parse_standard(uri: str) -> ParsedLink | None:
    parts = urlsplit(uri)
    host = parts.hostname or ""
    port = parts.port or 0
    if not host or port <= 0:
        return None
    query = query_map(parts.query)
    name = _display_name(parts.fragment or "", host)
    code, country, operator, dedicated = _meta(name, query)
    protocol = "vless" if uri.lower().startswith("vless://") else "trojan"
    return ParsedLink(
        protocol=protocol,
        name=name,
        host=host,
        port=port,
        country_code=code,
        country_name=country,
        operator_tag=operator,
        is_dedicated=dedicated,
        uri=uri.strip(),
        masked_ip=mask_host(host),
    )


def _parse_vmess(uri: str) -> ParsedLink | None:
    try:
        payload = json.loads(b64decode_loose(uri[8:]).decode("utf-8"))
    except (ValueError, UnicodeDecodeError, json.JSONDecodeError):
        return None
    if not isinstance(payload, dict):
        return None
    host = str(payload.get("add") or "").strip()
    try:
        port = int(payload.get("port") or 0)
    except (TypeError, ValueError):
        return None
    if not host or port <= 0:
        return None
    name = _display_name(str(payload.get("ps") or ""), host)
    query = {
        "country": str(payload.get("country") or ""),
        "dedicated": str(payload.get("dedicated") or ""),
    }
    code, country, operator, dedicated = _meta(name, query)
    return ParsedLink(
        protocol="vmess",
        name=name,
        host=host,
        port=port,
        country_code=code,
        country_name=country,
        operator_tag=operator,
        is_dedicated=dedicated,
        uri=uri.strip(),
        masked_ip=mask_host(host),
    )


def _split_host_port(hostpart: str) -> tuple[str, int] | None:
    hostpart = hostpart.strip()
    if hostpart.startswith("["):
        end = hostpart.find("]")
        if end < 0 or end + 2 > len(hostpart) or hostpart[end + 1] != ":":
            return None
        host = hostpart[1:end]
        try:
            port = int(hostpart[end + 2 :])
        except ValueError:
            return None
        return host, port
    if ":" not in hostpart:
        return None
    host, port_text = hostpart.rsplit(":", 1)
    try:
        port = int(port_text)
    except ValueError:
        return None
    return host, port


def _parse_ss(uri: str) -> ParsedLink | None:
    body = uri[5:]
    name = ""
    if "#" in body:
        body, frag = body.split("#", 1)
        name = unquote(frag)
    userinfo = ""
    hostpart = ""
    if "@" in body:
        userinfo, hostpart = body.rsplit("@", 1)
        try:
            decoded_user = b64decode_loose(userinfo).decode("utf-8")
            if ":" in decoded_user:
                userinfo = decoded_user
        except (ValueError, UnicodeDecodeError):
            userinfo = unquote(userinfo)
    else:
        try:
            decoded = b64decode_loose(body).decode("utf-8")
        except (ValueError, UnicodeDecodeError):
            return None
        if "@" not in decoded or ":" not in decoded:
            return None
        userinfo, hostpart = decoded.rsplit("@", 1)
    if ":" not in userinfo:
        return None
    parsed_host = _split_host_port(hostpart)
    if not parsed_host:
        return None
    host, port = parsed_host
    if not host or port <= 0:
        return None
    display = _display_name(name, host)
    code, country, operator, dedicated = _meta(display, {})
    return ParsedLink(
        protocol="shadowsocks",
        name=display,
        host=host,
        port=port,
        country_code=code,
        country_name=country,
        operator_tag=operator,
        is_dedicated=dedicated,
        uri=uri.strip(),
        masked_ip=mask_host(host),
    )


def _parse_json(uri: str) -> ParsedLink | None:
    try:
        payload = json.loads(uri)
    except json.JSONDecodeError:
        return None
    if not isinstance(payload, dict):
        return None
    outbound = payload
    if "outbounds" in payload and isinstance(payload["outbounds"], list) and payload["outbounds"]:
        outbound = payload["outbounds"][0]
    if not isinstance(outbound, dict):
        return None
    settings = outbound.get("settings") if isinstance(outbound.get("settings"), dict) else {}
    host = str(settings.get("address") or outbound.get("address") or "").strip()
    try:
        port = int(settings.get("port") or outbound.get("port") or 0)
    except (TypeError, ValueError):
        port = 0
    if not host or port <= 0:
        return None
    name = _display_name(str(payload.get("remarks") or outbound.get("tag") or ""), host)
    code, country, operator, dedicated = _meta(name, {})
    protocol = str(outbound.get("protocol") or "json")
    return ParsedLink(
        protocol=protocol,
        name=name,
        host=host,
        port=port,
        country_code=code,
        country_name=country,
        operator_tag=operator,
        is_dedicated=dedicated,
        uri=uri.strip(),
        masked_ip=mask_host(host),
    )


def explode_subscription(text: str) -> list[str]:
    raw = text.lstrip("\ufeff").strip()
    if not raw:
        return []
    if "://" not in raw:
        try:
            decoded = b64decode_loose(raw).decode("utf-8")
            if "://" in decoded:
                raw = decoded
        except (ValueError, UnicodeDecodeError):
            pass
    lines: list[str] = []
    for line in raw.splitlines():
        item = line.strip()
        if not item or item.startswith("#") or item.startswith("//"):
            continue
        lines.append(item)
    return lines


def parse_subscription(text: str) -> tuple[list[ParsedLink], int]:
    parsed: list[ParsedLink] = []
    skipped = 0
    for line in explode_subscription(text):
        try:
            item = parse_line(line)
        except Exception:
            item = None
        if item is None:
            skipped += 1
        else:
            parsed.append(item)
    return parsed, skipped
