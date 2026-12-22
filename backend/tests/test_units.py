import asyncio
from datetime import date

from app.jalali import format_jalali, gregorian_to_jalali, jalali_to_gregorian, parse_jalali_date
from app.links import normalize_support_url
from app.notify import AnnouncementHub
from app.parsers import mask_host, parse_line, parse_subscription


def test_jalali_known_dates_and_roundtrip():
    assert gregorian_to_jalali(2025, 3, 21) == (1404, 1, 1)
    assert gregorian_to_jalali(2025, 7, 10) == (1404, 4, 19)
    assert format_jalali(date(2025, 7, 10)) == "۱۴۰۴/۰۴/۱۹"
    assert parse_jalali_date("۱۴۰۴/۰۴/۱۹") == date(2025, 7, 10)
    for year in (2024, 2025, 2026):
        for month in (1, 6, 12):
            for day in (1, 15, 28):
                converted = gregorian_to_jalali(year, month, day)
                assert jalali_to_gregorian(*converted) == (year, month, day)


def test_parse_vless_reality_vmess_trojan_ss_and_subscription():
    vless = (
        "vless://8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f@fi.example.com:443"
        "?encryption=none&security=reality&sni=www.microsoft.com&fp=chrome&type=tcp&flow=xtls-rprx-vision"
        "#فنلاند ( ایرانسل )"
    )
    parsed = parse_line(vless)
    assert parsed is not None
    assert parsed.protocol == "vless"
    assert parsed.host == "fi.example.com"
    assert parsed.port == 443
    assert parsed.operator_tag == "ایرانسل"
    assert "ایرانسل" in parsed.name

    xhttp = "vless://8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f@us.example.com:8443?type=splithttp&security=tls#xhttp"
    xparsed = parse_line(xhttp)
    assert xparsed is not None and xparsed.port == 8443

    import base64
    import json

    vmess_body = base64.b64encode(
        json.dumps({"add": "vm.example.com", "port": "443", "ps": "آمریکا", "id": "uuid"}).encode()
    ).decode()
    vmess = parse_line(f"vmess://{vmess_body}")
    assert vmess is not None and vmess.protocol == "vmess" and vmess.host == "vm.example.com"

    trojan = parse_line("trojan://secret@tr.example.com:443?security=tls#تروجان")
    assert trojan is not None and trojan.protocol == "trojan"

    user = base64.b64encode(b"aes-256-gcm:pass").decode()
    shadowsocks = parse_line(f"ss://{user}@ss.example.com:8388#سایه")
    assert shadowsocks is not None and shadowsocks.protocol == "shadowsocks" and shadowsocks.port == 8388

    blob = base64.b64encode(f"{vless}\n{xhttp}\nnot a link\n".encode()).decode()
    items, skipped = parse_subscription(blob)
    assert len(items) == 2
    assert skipped == 1
    assert mask_host("89.1.2.147") == "89.**.**.147"
    assert parse_line("just text") is None


def test_support_link_normalization():
    assert normalize_support_url("https://t.me/solan", "telegram") == "https://t.me/solan"
    assert normalize_support_url("t.me/solan", "telegram") == "https://t.me/solan"
    assert normalize_support_url("@solan", "telegram") == "https://t.me/solan"
    assert normalize_support_url("wa.me/989121234567", "whatsapp") == "https://wa.me/989121234567"
    assert normalize_support_url("instagram.com/solan", "instagram") == "https://instagram.com/solan"
    assert normalize_support_url("", "telegram") == ""


def test_announcement_hub_delivers_to_subscriber():
    hub = AnnouncementHub()
    queue = hub.subscribe()
    asyncio.run(hub.publish({"id": 7, "title": "تعمیرات", "is_special": True}))
    assert queue.get_nowait()["id"] == 7
    assert hub.latest["title"] == "تعمیرات"
