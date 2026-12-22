from __future__ import annotations

import base64

from app.config import Settings
from app.main import create_app
from fastapi.testclient import TestClient
from tests.conftest import admin_headers

VLESS = (
    "vless://8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f@fi.example.com:443"
    "?encryption=none&security=reality&type=tcp&flow=xtls-rprx-vision#Finland"
)


def test_health_bootstrap_and_admin_page(client):
    health = client.get("/api/v1/health")
    assert health.status_code == 200
    assert health.json()["brand"] == "SolanVPN"
    boot = client.get("/api/v1/bootstrap")
    assert boot.status_code == 200
    assert boot.json()["guest_enabled"] is True
    assert boot.json()["purchase_url"].startswith("https://")
    page = client.get("/admin")
    assert page.status_code == 200
    assert "SolanVPN" in page.text
    assert "/static/logo.png" in page.text
    assert 'dir="rtl"' in page.text
    assert "حذف همه سرورها" in page.text
    assert "حذف همه اشتراک‌ها" in page.text
    assert "گزارش‌های کاربران و خرابی‌ها" in page.text
    assert "صولان وی‌پی‌ان" in page.text
    assert "بکاپ و بازگردانی" in page.text
    assert "دانلود فایل بکاپ" in page.text
    assert "آپلود و بازگردانی بکاپ" in page.text
    assert "سولان" not in page.text
    logo = client.get("/static/logo.png")
    assert logo.status_code == 200
    assert logo.content.startswith(b"\x89PNG")
    assert client.post("/api/v1/admin/login", json={"username": "admin", "password": "nope"}).status_code == 401


def test_user_crud_password_key_guest_and_referral(client):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "hcentury", "password": "123456", "expiry_days": 30, "unlimited": True, "max_devices": 2},
    )
    assert created.status_code == 200, created.text
    user = created.json()
    assert user["subscription_key"].startswith("SLN-")
    assert user["remaining_days"] == 30
    key = user["subscription_key"]
    referral = user["referral_code"]

    bad = client.post(
        "/api/v1/auth/login",
        json={"username": "hcentury", "password": "wrong", "device_id": "d1", "device_model": "POCO"},
    )
    assert bad.status_code == 401

    login = client.post(
        "/api/v1/auth/login",
        json={"username": "hcentury", "password": "123456", "device_id": "d1", "device_model": "POCO-2311DRK48G"},
    )
    assert login.status_code == 200, login.text
    token = login.json()["access_token"]
    auth = {"Authorization": f"Bearer {token}"}
    account = client.get("/api/v1/account", headers=auth)
    assert account.json()["username"] == "hcentury"
    assert account.json()["status"] == "active"
    assert account.json()["is_unlimited"] is True

    other = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "friend", "password": "123456", "expiry_days": 10, "unlimited": False, "traffic_limit_gb": 5},
    )
    assert other.status_code == 200
    referred = client.post(
        "/api/v1/auth/key",
        json={
            "subscription_key": other.json()["subscription_key"],
            "device_id": "friend-phone",
            "device_model": "Redmi Note 9S",
            "referral_code": referral,
        },
    )
    assert referred.status_code == 200, referred.text
    assert referred.json()["account"]["username"] == "friend"

    guest = client.post("/api/v1/auth/guest", json={"device_id": "guest-1", "device_model": "Android"})
    assert guest.status_code == 200
    assert guest.json()["account"]["is_guest"] is True
    client.put("/api/v1/admin/settings", headers=headers, json={"guest_login_enabled": False, "purchase_url": "https://example.com/buy", "support_url": "https://example.com/help"})
    assert client.post("/api/v1/auth/guest", json={"device_id": "guest-2", "device_model": "Android"}).status_code == 403
    assert client.get("/api/v1/bootstrap").json()["purchase_url"] == "https://example.com/buy"

    updated = client.put(f"/api/v1/admin/users/{user['id']}", headers=headers, json={"is_active": False})
    assert updated.json()["status"] == "disabled"
    assert client.delete(f"/api/v1/admin/users/{other.json()['id']}", headers=headers).status_code == 200


def test_servers_import_devices_limits_and_news(client, monkeypatch):
    headers = admin_headers(client)
    user = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "limited", "password": "123456", "expiry_days": 0, "unlimited": False, "traffic_limit_gb": 0, "max_devices": 1},
    ).json()
    # expiry_days 0 means expires now-ish; status may be expired depending on clock. Force past date.
    client.put(
        f"/api/v1/admin/users/{user['id']}",
        headers=headers,
        json={"expires_at": "2020-01-01T00:00:00", "traffic_limit_gb": 1, "unlimited": False, "max_devices": 1, "is_active": True},
    )
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "limited", "password": "123456", "device_id": "only", "device_model": "Phone"},
    )
    assert login.status_code == 200
    assert login.json()["account"]["status"] == "expired"
    auth = {"Authorization": f"Bearer {login.json()['access_token']}"}
    second = client.post(
        "/api/v1/auth/login",
        json={"username": "limited", "password": "123456", "device_id": "extra", "device_model": "Phone"},
    )
    assert second.status_code == 403
    assert "تک‌کاربره" in second.json()["detail"]

    server = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={"name": "فنلاند", "config_uri": VLESS, "country_code": "FI", "is_ai": False, "is_recommended": True},
    )
    assert server.status_code == 200, server.text
    hidden = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={"name": "off", "config_uri": VLESS.replace("fi.example.com", "off.example.com"), "is_active": False},
    )
    assert hidden.status_code == 200
    blocked_servers = client.get("/api/v1/servers", headers=auth)
    assert blocked_servers.status_code == 403
    assert "منقضی" in blocked_servers.json()["detail"]
    assert client.get("/api/v1/servers").status_code == 401

    blob = base64.b64encode((VLESS.replace("fi.example.com", "sub.example.com") + "\n").encode()).decode()

    async def fake_fetch(url: str) -> str:
        assert url.startswith("https://1.1.1.1/")
        return blob

    monkeypatch.setattr("app.routers.admin.fetch_text", fake_fetch)
    imported = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": "https://1.1.1.1/sub", "name": "xui"})
    assert imported.status_code == 200, imported.text
    assert imported.json()["imported"] == 1
    synced = client.post(f"/api/v1/admin/subscriptions/{imported.json()['subscription_id']}/sync", headers=headers)
    assert synced.status_code == 200
    assert synced.json()["updated"] == 1

    text_import = client.post(
        "/api/v1/admin/servers/import-text",
        headers=headers,
        json={"text": "trojan://secret@tr.example.com:443#تروجان\nbad line"},
    )
    assert text_import.json()["imported"] == 1
    assert text_import.json()["skipped"] == 1

    beat = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "only", "device_model": "Phone", "upload_bytes": 2_000_000, "download_bytes": 3_000_000},
    )
    assert beat.status_code == 200
    again = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "only", "device_model": "Phone", "upload_bytes": 2_500_000, "download_bytes": 4_000_000},
    )
    assert again.json()["account"]["traffic_used_gb"] > 0
    devices = client.get("/api/v1/devices", headers=auth).json()["devices"]
    assert devices[0]["device_model"] == "Phone"
    admin_devices = client.get("/api/v1/admin/devices", headers=headers).json()["devices"]
    target = next(item for item in admin_devices if item["device_id"] == "only")
    assert client.post(f"/api/v1/admin/devices/{target['id']}/revoke", headers=headers).status_code == 200
    assert client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "only", "upload_bytes": 2_500_000, "download_bytes": 4_000_000},
    ).status_code == 401

    news = client.post(
        "/api/v1/admin/announcements",
        headers=headers,
        json={"title": "تست", "body": "اعلان معمولی", "is_special": False, "jalali_date": "۱۴۰۴/۰۴/۱۹", "is_active": True},
    )
    assert news.status_code == 200
    special = client.post(
        "/api/v1/admin/announcements",
        headers=headers,
        json={"title": "اعلان ویژه", "body": "ویژه", "is_special": True, "jalali_date": "۱۴۰۴/۰۵/۲۵"},
    )
    faq = client.post(
        "/api/v1/admin/faqs",
        headers=headers,
        json={"question": "چگونه اتصال بهتری داشته باشیم؟", "answer": "سرور نزدیک را انتخاب کنید", "sort_order": 1},
    )
    assert faq.status_code == 200
    fresh = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "reader", "password": "123456", "expiry_days": 5, "max_devices": 2},
    )
    session = client.post(
        "/api/v1/auth/login",
        json={"username": "reader", "password": "123456", "device_id": "reader", "device_model": "Android"},
    )
    reader = {"Authorization": f"Bearer {session.json()['access_token']}"}
    feed = client.get("/api/v1/news", headers=reader)
    assert feed.json()["unread_count"] >= 2
    seen = client.get(f"/api/v1/news?since_id={special.json()['id']}", headers=reader)
    assert seen.json()["unread_count"] == 0
    assert client.get("/api/v1/faq", headers=reader).json()["items"]
    assert client.get("/api/v1/admin/stats", headers=headers).json()["users"] >= 2
    assert client.get("/api/v1/admin/stats").status_code == 401


def test_link_code_support_and_dns(client):
    headers = admin_headers(client)
    owner = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "owner", "password": "123456", "expiry_days": 12, "max_devices": 3},
    ).json()
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "owner", "password": "123456", "device_id": "main", "device_model": "POCO"},
    )
    auth = {"Authorization": f"Bearer {login.json()['access_token']}"}
    link = client.post("/api/v1/devices/link-code", headers=auth)
    assert link.status_code == 200
    code = link.json()["code"]
    assert len(code) == 8 and code.isdigit()
    joined = client.post(
        "/api/v1/auth/link",
        json={"code": code, "device_id": "second", "device_model": "Redmi"},
    )
    assert joined.status_code == 200, joined.text
    assert joined.json()["account"]["username"] == "owner"
    assert client.post("/api/v1/auth/link", json={"code": code, "device_id": "third", "device_model": "X"}).status_code == 400
    assert client.post("/api/v1/auth/link", json={"code": "12345678", "device_id": "z", "device_model": "X"}).status_code == 400

    ticket = client.post(
        "/api/v1/support/tickets",
        headers=auth,
        json={"topic": "technical", "body": "اتصال قطع می‌شود"},
    )
    assert ticket.status_code == 200, ticket.text
    ticket_id = ticket.json()["id"]
    reply = client.post(
        f"/api/v1/admin/support/tickets/{ticket_id}/reply",
        headers=headers,
        json={"body": "سرور دیگری را امتحان کنید"},
    )
    assert reply.status_code == 200
    listing = client.get("/api/v1/support/tickets", headers=auth).json()["tickets"]
    assert listing[0]["messages"][-1]["sender"] == "admin"
    assert client.post(f"/api/v1/admin/support/tickets/{ticket_id}/close", headers=headers).status_code == 200
    assert client.post(
        f"/api/v1/support/tickets/{ticket_id}/messages",
        headers=auth,
        json={"body": "بعد از بستن"},
    ).status_code == 400

    presets = client.get("/api/v1/dns/presets", headers=auth).json()["presets"]
    assert any(item["name"] == "کلودفلر (پرسرعت جهانی)" for item in presets)
    public = client.get("/api/v1/dns").json()["presets"]
    boot = client.get("/api/v1/bootstrap").json()["dns"]
    names = [item["name"] for item in public]
    assert names == [item["name"] for item in boot]
    assert "شکن (تحریم‌شکن)" in names
    assert "الکترو (گیم و تحریم‌شکن)" in names
    assert "رادار گیم (کاهش پینگ بازی)" in names
    assert "۴۰۳ آنلاین (تحریم‌شکن و برنامه‌نویسی)" in names
    assert "بگذر (تحریم‌شکن)" in names
    assert "گوگل (پایدار جهانی)" in names
    assert "ادگارد (مسدودسازی تبلیغات)" in names
    assert "Quad9 (امنیت و حریم خصوصی)" in names
    assert len(public) >= 9
    created = client.post(
        "/api/v1/admin/dns",
        headers=headers,
        json={"name": "دلخواه", "group_name": "general", "primary_ip": "1.0.0.1", "secondary_ip": ""},
    )
    assert created.status_code == 200
    assert client.delete(f"/api/v1/admin/dns/{created.json()['id']}", headers=headers).status_code == 200
    sites = client.get("/api/v1/routes/sites", headers=auth).json()["sites"]
    assert sites
    assert client.post("/api/v1/devices/logout", headers=auth).status_code == 200
    assert client.get("/api/v1/account", headers=auth).status_code == 401
    assert owner["id"]


def test_announcement_push_endpoints(client):
    headers = admin_headers(client)
    created_user = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "notifyme", "password": "123456", "expiry_days": 10, "unlimited": True, "max_devices": 1},
    )
    assert created_user.status_code == 200, created_user.text
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "notifyme", "password": "123456", "device_id": "phone-1", "device_model": "A53"},
    )
    assert login.status_code == 200, login.text
    auth = {"Authorization": "Bearer " + login.json()["access_token"]}
    assert client.get("/api/v1/notifications/latest", headers=auth).status_code == 200
    created = client.post(
        "/api/v1/admin/announcements",
        headers=headers,
        json={"title": "تعمیرات", "body": "سرور امشب به‌روز می‌شود", "is_special": True, "jalali_date": "۱۴۰۵/۰۹/۳۰", "is_active": True},
    )
    assert created.status_code == 200, created.text
    latest = client.get("/api/v1/notifications/latest", headers=auth).json()
    assert latest["latest_id"] == created.json()["id"]
    assert latest["item"]["is_special"] is True
    news = client.get("/api/v1/news?since_id=0", headers=auth).json()
    assert any(item["title"] == "تعمیرات" for item in news["items"])
    account = client.get("/api/v1/account", headers=auth).json()
    assert "used_bytes" in account
    assert "created_at" in account
    assert client.get("/api/v1/notifications/stream").status_code == 401
    assert client.get("/api/v1/announcements/stream").status_code == 401
    saved_token = client.post("/api/v1/devices/push-token", headers=auth, json={"token": "fcm-device-token-1", "provider": "fcm"})
    assert saved_token.status_code == 200, saved_token.text
    assert saved_token.json()["ok"] is True
    saved = client.put(
        "/api/v1/admin/settings",
        headers=headers,
        json={
            "guest_login_enabled": True,
            "purchase_url": "https://t.me/solanvpn",
            "support_url": "https://t.me/solanvpn",
            "support_whatsapp_url": "wa.me/989121234567",
            "support_telegram_url": "@solanhelp",
            "support_instagram_url": "instagram.com/solanvpn",
        },
    )
    assert saved.status_code == 200, saved.text
    boot = client.get("/api/v1/bootstrap").json()
    assert boot["support_whatsapp_url"] == "https://wa.me/989121234567"
    assert boot["support_telegram_url"] == "https://t.me/solanhelp"
    assert boot["support_instagram_url"] == "https://instagram.com/solanvpn"
    settings = client.get("/api/v1/admin/settings", headers=headers).json()
    assert settings["support_telegram_url"] == "https://t.me/solanhelp"


def test_admin_deletes_one_and_all_servers_and_subscriptions(client, monkeypatch):
    headers = admin_headers(client)
    assert client.delete("/api/v1/admin/servers").status_code == 401
    assert client.delete("/api/v1/admin/subscriptions").status_code == 401
    assert client.delete("/api/v1/admin/servers/1").status_code == 401
    assert client.delete("/api/v1/admin/subscriptions/1").status_code == 401

    first = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={"name": "فنلاند", "config_uri": VLESS, "country_code": "FI"},
    )
    second = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={"name": "آلمان", "config_uri": VLESS.replace("fi.example.com", "de.example.com"), "country_code": "DE"},
    )
    assert first.status_code == 200, first.text
    assert second.status_code == 200, second.text
    removed = client.delete(f"/api/v1/admin/servers/{first.json()['id']}", headers=headers)
    assert removed.status_code == 200
    assert removed.json()["ok"] is True
    remaining = client.get("/api/v1/admin/servers", headers=headers).json()["servers"]
    assert [row["id"] for row in remaining] == [second.json()["id"]]
    assert client.delete("/api/v1/admin/servers/9999", headers=headers).status_code == 404

    blob = base64.b64encode((VLESS.replace("fi.example.com", "sub.example.com") + "\n").encode()).decode()

    async def fake_fetch(url: str) -> str:
        assert url.startswith("https://1.1.1.1/")
        return blob

    monkeypatch.setattr("app.routers.admin.fetch_text", fake_fetch)
    imported = client.post(
        "/api/v1/admin/servers/import-url",
        headers=headers,
        json={"url": "https://1.1.1.1/sub", "name": "xui"},
    )
    assert imported.status_code == 200, imported.text
    sub_id = imported.json()["subscription_id"]
    hosts = {row["host"] for row in client.get("/api/v1/admin/servers", headers=headers).json()["servers"]}
    assert "sub.example.com" in hosts
    assert "de.example.com" in hosts

    deleted_sub = client.delete(f"/api/v1/admin/subscriptions/{sub_id}", headers=headers)
    assert deleted_sub.status_code == 200
    assert deleted_sub.json()["deleted_configs"] == 1
    assert client.get("/api/v1/admin/subscriptions", headers=headers).json()["subscriptions"] == []
    hosts = {row["host"] for row in client.get("/api/v1/admin/servers", headers=headers).json()["servers"]}
    assert hosts == {"de.example.com"}
    assert client.delete("/api/v1/admin/subscriptions/9999", headers=headers).status_code == 404

    again = client.post(
        "/api/v1/admin/servers/import-url",
        headers=headers,
        json={"url": "https://1.1.1.1/sub-two", "name": "xui-two"},
    )
    assert again.status_code == 200, again.text
    wiped_subs = client.delete("/api/v1/admin/subscriptions", headers=headers)
    assert wiped_subs.status_code == 200
    assert wiped_subs.json()["deleted"] == 1
    assert wiped_subs.json()["deleted_configs"] == 1
    assert client.get("/api/v1/admin/subscriptions", headers=headers).json()["subscriptions"] == []
    hosts = {row["host"] for row in client.get("/api/v1/admin/servers", headers=headers).json()["servers"]}
    assert hosts == {"de.example.com"}

    wiped_servers = client.delete("/api/v1/admin/servers", headers=headers)
    assert wiped_servers.status_code == 200
    assert wiped_servers.json()["deleted"] == 1
    assert client.get("/api/v1/admin/servers", headers=headers).json()["servers"] == []
    empty = client.delete("/api/v1/admin/servers", headers=headers)
    assert empty.status_code == 200
    assert empty.json()["deleted"] == 0


def test_user_reports_are_sanitized_listed_and_deleted(client):
    headers = admin_headers(client)
    assert client.get("/api/v1/admin/reports").status_code == 401
    assert client.delete("/api/v1/admin/reports").status_code == 401
    bad = client.post("/api/v1/reports", json={"report_type": "other", "summary": "x"})
    assert bad.status_code == 400
    created = client.post(
        "/api/v1/reports",
        json={
            "report_type": "crash",
            "summary": "بسته شد",
            "logs": "token=secret-token vless://11111111-1111-1111-1111-111111111111@host:443 Bearer abc.def 8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f",
            "device_model": "Pixel",
            "android_version": "14",
            "app_version": "1.0.0",
            "username": "hcentury",
        },
    )
    assert created.status_code == 200, created.text
    report_id = created.json()["id"]
    listed = client.get("/api/v1/admin/reports", headers=headers)
    assert listed.status_code == 200
    rows = listed.json()["reports"]
    assert rows[0]["id"] == report_id
    assert rows[0]["report_type"] == "crash"
    assert "vless://" not in rows[0]["logs"]
    assert "secret-token" not in rows[0]["logs"]
    assert "8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f" not in rows[0]["logs"]
    assert "Bearer abc.def" not in rows[0]["logs"]
    assert client.delete(f"/api/v1/admin/reports/{report_id}", headers=headers).status_code == 200
    assert client.get("/api/v1/admin/reports", headers=headers).json()["reports"] == []
    again = client.post("/api/v1/reports", json={"report_type": "manual", "summary": "وصل نشد", "logs": "خطای اتصال"})
    assert again.status_code == 200
    wiped = client.delete("/api/v1/admin/reports", headers=headers)
    assert wiped.status_code == 200
    assert wiped.json()["deleted"] == 1
    assert client.delete("/api/v1/admin/reports/9999", headers=headers).status_code == 404


def test_referral_reseller_and_device_code_paths(client):
    headers = admin_headers(client)
    owner = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "referrer", "password": "123456", "expiry_days": 20, "unlimited": True, "max_devices": 2},
    ).json()
    guestish = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "newbie", "password": "123456", "expiry_days": 20, "unlimited": True, "max_devices": 1},
    ).json()
    login = client.post(
        "/api/v1/auth/login",
        json={
            "username": "newbie",
            "password": "123456",
            "device_id": "phone-a",
            "device_fingerprint": "fp-newbie",
            "device_model": "Pixel 8",
            "os_version": "14",
            "app_version": "1.0.0",
        },
    )
    assert login.status_code == 200, login.text
    auth = {"Authorization": "Bearer " + login.json()["access_token"]}
    applied = client.post("/api/v1/account/referral", headers=auth, json={"code": owner["referral_code"]})
    assert applied.status_code == 200, applied.text
    assert applied.json()["referred"] is True
    again = client.post("/api/v1/account/referral", headers=auth, json={"code": owner["referral_code"]})
    assert again.status_code == 400
    assert "قبلاً" in again.json()["detail"]

    devices = client.get("/api/v1/account/devices", headers=auth).json()["devices"]
    assert devices[0]["device_model"] == "Pixel 8"
    assert devices[0]["os_version"] == "14"
    assert devices[0]["app_version"] == "1.0.0"
    assert devices[0]["is_primary"] is True

    blocked = client.post("/api/v1/account/device-code", headers=auth)
    assert blocked.status_code == 409
    assert "سقف دستگاه" in blocked.json()["detail"]

    saved = client.put(
        "/api/v1/admin/settings",
        headers=headers,
        json={
            "guest_login_enabled": True,
            "purchase_url": "https://example.com/buy",
            "support_url": "https://example.com/help",
            "reseller_url": "",
        },
    )
    assert saved.status_code == 200, saved.text
    assert client.get("/api/v1/bootstrap").json()["reseller_url"] == ""
    requested = client.post("/api/v1/reseller-requests", headers=auth, json={"note": "می‌خواهم نماینده شوم", "device_model": "Pixel 8"})
    assert requested.status_code == 200, requested.text
    listed = client.get("/api/v1/admin/reseller-requests", headers=headers).json()["requests"]
    assert listed[0]["username"] == "newbie"
    assert "نماینده" in listed[0]["note"]
    page = client.get("/admin")
    assert "درخواست‌های نمایندگی" in page.text
    assert "آزاد کردن دستگاه‌ها" in page.text
    assert guestish["id"]


def test_guest_trial_survives_clear_data_without_reset(client):
    headers = admin_headers(client)
    saved = client.put(
        "/api/v1/admin/settings",
        headers=headers,
        json={
            "guest_enabled": True,
            "guest_login_enabled": True,
            "guest_quota_gb": 1.5,
            "guest_days": 3,
            "purchase_url": "https://example.com/buy",
            "support_url": "https://example.com/help",
        },
    )
    assert saved.status_code == 200, saved.text
    settings = client.get("/api/v1/admin/settings", headers=headers).json()
    assert settings["guest_quota_gb"] == 1.5
    assert settings["guest_days"] == 3

    first = client.post(
        "/api/v1/auth/guest",
        json={"device_fingerprint": "fp-guest-phone", "device_model": "Galaxy A53", "os_version": "14", "app_version": "1.0.0"},
    )
    assert first.status_code == 200, first.text
    account = first.json()["account"]
    assert account["is_guest"] is True
    assert account["traffic_limit_gb"] == 1.5
    assert account["remaining_days"] == 3
    token = first.json()["access_token"]
    auth = {"Authorization": "Bearer " + token}
    beat = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "fp-guest-phone", "device_model": "Galaxy A53", "upload_bytes": 200_000_000, "download_bytes": 100_000_000},
    )
    assert beat.status_code == 200, beat.text
    used = beat.json()["account"]["used_bytes"]
    assert used == 300_000_000
    assert client.post("/api/v1/auth/logout", headers=auth).status_code == 200

    again = client.post(
        "/api/v1/auth/guest",
        json={"device_fingerprint": "fp-guest-phone", "device_model": "Galaxy A53"},
    )
    assert again.status_code == 200, again.text
    restored = again.json()["account"]
    assert restored["username"] == account["username"]
    assert restored["used_bytes"] == used
    assert restored["traffic_limit_bytes"] == account["traffic_limit_bytes"]
    assert restored["expires_at"] == account["expires_at"]

    auth2 = {"Authorization": "Bearer " + again.json()["access_token"]}
    limit = restored["traffic_limit_bytes"]
    exhausted = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth2,
        json={"device_id": "fp-guest-phone", "upload_bytes": limit, "download_bytes": 0},
    )
    assert exhausted.status_code == 200
    assert exhausted.json()["account"]["status"] == "limited"
    denied = client.post(
        "/api/v1/auth/guest",
        json={"device_fingerprint": "fp-guest-phone", "device_model": "Galaxy A53"},
    )
    assert denied.status_code == 403
    assert denied.json()["detail"] == "اشتراک مهمان (رایگان) این گوشی قبلاً استفاده شده است. برای ادامه، اشتراک تهیه کنید."

    other = client.post(
        "/api/v1/auth/guest",
        json={"device_fingerprint": "fp-other-phone", "device_model": "Pixel"},
    )
    assert other.status_code == 200, other.text
    assert other.json()["account"]["used_bytes"] == 0
    assert other.json()["account"]["username"] != account["username"]


def test_single_user_binding_logout_and_admin_reset(client):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "solo", "password": "123456", "expiry_days": 15, "unlimited": True, "max_devices": 1},
    ).json()
    first = client.post(
        "/api/v1/auth/login",
        json={"username": "solo", "password": "123456", "device_fingerprint": "fp-one", "device_model": "Phone A"},
    )
    assert first.status_code == 200, first.text
    same = client.post(
        "/api/v1/auth/key",
        json={"subscription_key": created["subscription_key"], "device_fingerprint": "fp-one", "device_model": "Phone A"},
    )
    assert same.status_code == 200, same.text
    blocked = client.post(
        "/api/v1/auth/login",
        json={"username": "solo", "password": "123456", "device_fingerprint": "fp-two", "device_model": "Phone B"},
    )
    assert blocked.status_code == 403
    assert blocked.json()["detail"] == "این اشتراک تک‌کاربره است و قبلاً روی گوشی دیگری فعال شده است. ابتدا از گوشی قبلی خارج شوید یا به پشتیبانی پیام دهید."

    auth = {"Authorization": "Bearer " + first.json()["access_token"]}
    assert client.post("/api/v1/auth/logout", headers=auth).status_code == 200
    moved = client.post(
        "/api/v1/auth/login",
        json={"username": "solo", "password": "123456", "device_fingerprint": "fp-two", "device_model": "Phone B"},
    )
    assert moved.status_code == 200, moved.text

    users = client.get("/api/v1/admin/users", headers=headers).json()["users"]
    solo = next(item for item in users if item["username"] == "solo")
    assert solo["bound_devices"] == 1
    assert solo["max_devices"] == 1
    reset = client.post(f"/api/v1/admin/users/{created['id']}/reset-devices", headers=headers)
    assert reset.status_code == 200, reset.text
    assert reset.json()["bound_devices"] == 0
    back = client.post(
        "/api/v1/auth/login",
        json={"username": "solo", "password": "123456", "device_fingerprint": "fp-one", "device_model": "Phone A"},
    )
    assert back.status_code == 200, back.text

    multi = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "family", "password": "123456", "expiry_days": 15, "unlimited": True, "max_devices": 2},
    )
    assert multi.status_code == 200
    assert client.post("/api/v1/auth/login", json={"username": "family", "password": "123456", "device_fingerprint": "fam-1", "device_model": "A"}).status_code == 200
    assert client.post("/api/v1/auth/login", json={"username": "family", "password": "123456", "device_fingerprint": "fam-2", "device_model": "B"}).status_code == 200
    full = client.post("/api/v1/auth/login", json={"username": "family", "password": "123456", "device_fingerprint": "fam-3", "device_model": "C"})
    assert full.status_code == 403
    assert full.json()["detail"] == "سقف مجاز دستگاه‌های این اشتراک (2 دستگاه) تکمیل شده است."


def test_curated_dns_seed_keeps_custom_presets_and_admin_can_edit(tmp_path):
    settings = Settings(
        db_path=str(tmp_path / "dns.db"),
        secret_key="test-secret",
        admin_username="admin",
        admin_password="admin-pass",
        seed_demo=False,
        bcrypt_rounds=4,
    )
    with TestClient(create_app(settings)) as first:
        headers = admin_headers(first)
        created = first.post(
            "/api/v1/admin/dns",
            headers=headers,
            json={"name": "دی‌ان‌اس مدیر", "group_name": "general", "primary_ip": "203.0.113.53", "secondary_ip": "203.0.113.54"},
        )
        assert created.status_code == 200, created.text
        cloudflare = next(item for item in first.get("/api/v1/admin/dns", headers=headers).json()["presets"] if item["primary_ip"] == "1.1.1.1")
        updated = first.put(
            f"/api/v1/admin/dns/{cloudflare['id']}",
            headers=headers,
            json={"name": "کلودفلر سفارشی", "group_name": "general", "primary_ip": "1.1.1.1", "secondary_ip": "1.0.0.1", "sort_order": 6},
        )
        assert updated.status_code == 200, updated.text
        assert updated.json()["name"] == "کلودفلر سفارشی"

    with TestClient(create_app(settings)) as second:
        names = [item["name"] for item in second.get("/api/v1/dns").json()["presets"]]
        assert "دی‌ان‌اس مدیر" in names
        assert "کلودفلر سفارشی" in names
        assert "شکن (تحریم‌شکن)" in names
        assert names.count("کلودفلر (پرسرعت جهانی)") == 0
