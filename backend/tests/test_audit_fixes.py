from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from app.config import Settings
from tests.conftest import admin_headers


def _create_user(client, username: str, **extra):
    headers = admin_headers(client)
    payload = {
        "username": username,
        "password": "123456",
        "expiry_days": 10,
        "unlimited": True,
        "max_devices": 2,
    }
    payload.update(extra)
    created = client.post("/api/v1/admin/users", headers=headers, json=payload)
    assert created.status_code == 200, created.text
    return created.json()


def _login(client, username: str, device: str = "audit-phone"):
    response = client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": "123456", "device_id": device, "device_model": "Pixel"},
    )
    assert response.status_code == 200, response.text
    return response.json()


def test_seed_demo_defaults_to_false(monkeypatch):
    monkeypatch.delenv("SOLAN_SEED_DEMO", raising=False)
    monkeypatch.setenv("JWT_SECRET", "test-secret")
    monkeypatch.setenv("SOLAN_ADMIN_PASSWORD", "unused-for-this-check")
    assert Settings.from_env().seed_demo is False


def test_traffic_reset_does_not_recharge_old_lifetime_bytes(client):
    user = _create_user(client, "reset-user", unlimited=False, traffic_limit_gb=5)
    auth_body = _login(client, "reset-user")
    headers = {"Authorization": "Bearer " + auth_body["access_token"]}
    first = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={"device_id": "audit-phone", "upload_bytes": 4_000, "download_bytes": 6_000},
    )
    assert first.status_code == 200, first.text
    assert first.json()["account"]["used_bytes"] == 10_000
    assert first.json()["traffic_reset_epoch"] == 0

    reset = client.post(f"/api/v1/admin/users/{user['id']}/reset-traffic", headers=admin_headers(client))
    assert reset.status_code == 200, reset.text
    assert reset.json()["used_bytes"] == 0
    assert reset.json()["traffic_reset_epoch"] == 1

    again = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={"device_id": "audit-phone", "upload_bytes": 4_000, "download_bytes": 6_000},
    )
    assert again.status_code == 200, again.text
    assert again.json()["account"]["used_bytes"] == 0
    assert again.json()["account"]["traffic_reset_epoch"] == 1

    grown = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={"device_id": "audit-phone", "upload_bytes": 4_100, "download_bytes": 6_050},
    )
    assert grown.json()["account"]["used_bytes"] == 150


def test_stale_epoch_and_restarted_counters_do_not_recharge_reset_traffic(client):
    user = _create_user(client, "epoch-user", unlimited=False, traffic_limit_gb=5)
    auth_body = _login(client, "epoch-user", "epoch-phone")
    headers = {"Authorization": "Bearer " + auth_body["access_token"]}
    first = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={
            "device_id": "epoch-phone",
            "upload_bytes": 4_000,
            "download_bytes": 6_000,
            "traffic_reset_epoch": 0,
        },
    )
    assert first.json()["account"]["used_bytes"] == 10_000

    reset = client.post(f"/api/v1/admin/users/{user['id']}/reset-traffic", headers=admin_headers(client))
    assert reset.json()["traffic_reset_epoch"] == 1

    restarted = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={
            "device_id": "epoch-phone",
            "upload_bytes": 0,
            "download_bytes": 0,
            "traffic_reset_epoch": 1,
        },
    )
    assert restarted.status_code == 200, restarted.text
    assert restarted.json()["account"]["used_bytes"] == 0

    stale = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={
            "device_id": "epoch-phone",
            "upload_bytes": 4_000,
            "download_bytes": 6_000,
            "traffic_reset_epoch": 0,
        },
    )
    assert stale.status_code == 200, stale.text
    assert stale.json()["account"]["used_bytes"] == 0
    assert stale.json()["traffic_reset_epoch"] == 1

    fresh = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={
            "device_id": "epoch-phone",
            "upload_bytes": 120,
            "download_bytes": 30,
            "traffic_reset_epoch": 1,
        },
    )
    assert fresh.json()["account"]["used_bytes"] == 150


def test_duplicate_heartbeats_do_not_double_count(client):
    _create_user(client, "race-user")
    token = _login(client, "race-user", "race-phone")["access_token"]
    headers = {"Authorization": "Bearer " + token}

    def beat():
        return client.post(
            "/api/v1/devices/heartbeat",
            headers=headers,
            json={"device_id": "race-phone", "upload_bytes": 2_000, "download_bytes": 3_000},
        )

    with ThreadPoolExecutor(max_workers=4) as pool:
        responses = list(pool.map(lambda _: beat(), range(4)))
    assert all(item.status_code == 200 for item in responses), [item.text for item in responses]
    account = client.get("/api/v1/account", headers=headers)
    assert account.json()["used_bytes"] == 5_000


def test_inactive_users_cannot_list_servers_and_heartbeat_asks_disconnect(client):
    headers = admin_headers(client)
    server = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={
            "name": "فنلاند",
            "config_uri": "vless://8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f@fi.example.com:443?encryption=none&security=reality&type=tcp#Finland",
            "country_code": "FI",
        },
    )
    assert server.status_code == 200, server.text

    cases = (
        ("limited-user", {"unlimited": False, "traffic_limit_gb": 0}),
        ("expired-user", {"expires_at": "2020-01-01T00:00:00"}),
        ("disabled-user", {"is_active": False}),
    )
    for username, extra in cases:
        _create_user(client, username, **extra)
        login = _login(client, username, username)
        token = {"Authorization": "Bearer " + login["access_token"]}
        listed = client.get("/api/v1/servers", headers=token)
        assert listed.status_code == 403, listed.text
        assert "config_uri" not in listed.text
        beat = client.post(
            "/api/v1/devices/heartbeat",
            headers=token,
            json={"device_id": username, "upload_bytes": 0, "download_bytes": 0},
        )
        assert beat.status_code == 200, beat.text
        assert beat.json()["disconnect"] is True
        assert beat.json()["account"]["status"] in {"limited", "expired", "disabled"}
        me = client.get("/api/v1/account", headers=token)
        assert me.status_code == 200
        assert me.json()["status"] in {"limited", "expired", "disabled"}


def test_mobile_auth_rate_limits_and_real_ip(client):
    _create_user(client, "rate-user")
    for index in range(10):
        failed = client.post(
            "/api/v1/auth/login",
            headers={"X-Real-IP": "203.0.113.10", "X-Forwarded-For": f"198.51.100.{index}"},
            json={"username": "rate-user", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
        )
        assert failed.status_code == 401, failed.text
    blocked = client.post(
        "/api/v1/auth/login",
        headers={"X-Real-IP": "203.0.113.10", "X-Forwarded-For": "198.51.100.200"},
        json={"username": "rate-user", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
    )
    assert blocked.status_code == 429

    other_ip = client.post(
        "/api/v1/auth/login",
        headers={"X-Real-IP": "203.0.113.77", "X-Forwarded-For": "203.0.113.10"},
        json={"username": "other-rate", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
    )
    assert other_ip.status_code == 401

    _create_user(client, "user-a")
    _create_user(client, "user-b")
    for _ in range(10):
        failed = client.post(
            "/api/v1/auth/login",
            headers={"X-Real-IP": "203.0.113.50", "X-Forwarded-For": "198.51.100.1"},
            json={"username": "user-a", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
        )
        assert failed.status_code == 401, failed.text
    blocked_pair = client.post(
        "/api/v1/auth/login",
        headers={"X-Real-IP": "203.0.113.50", "X-Forwarded-For": "198.51.100.2"},
        json={"username": "user-a", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
    )
    assert blocked_pair.status_code == 429
    other_ip_same_user = client.post(
        "/api/v1/auth/login",
        headers={"X-Real-IP": "203.0.113.51", "X-Forwarded-For": "198.51.100.3"},
        json={"username": "user-a", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
    )
    assert other_ip_same_user.status_code == 401
    same_ip_other_user = client.post(
        "/api/v1/auth/login",
        headers={"X-Real-IP": "203.0.113.50", "X-Forwarded-For": "198.51.100.4"},
        json={"username": "user-b", "password": "wrong", "device_id": "rate-phone", "device_model": "Pixel"},
    )
    assert same_ip_other_user.status_code == 401

    _create_user(client, "success-rate")
    for index in range(12):
        ok = client.post(
            "/api/v1/auth/login",
            headers={"X-Real-IP": "203.0.113.60", "X-Forwarded-For": f"198.51.100.{index}"},
            json={"username": "success-rate", "password": "123456", "device_id": "success-phone", "device_model": "Pixel"},
        )
        assert ok.status_code == 200, ok.text

    for _ in range(10):
        guest = client.post(
            "/api/v1/auth/guest",
            headers={"X-Real-IP": "203.0.113.40", "X-Forwarded-For": "198.51.100.3"},
            json={"device_id": "guest-rate", "device_fingerprint": "guest-rate", "device_model": "Pixel"},
        )
        assert guest.status_code == 200, guest.text
    blocked_guest = client.post(
        "/api/v1/auth/guest",
        headers={"X-Real-IP": "203.0.113.40", "X-Forwarded-For": "198.51.100.4"},
        json={"device_id": "guest-rate", "device_fingerprint": "guest-rate", "device_model": "Pixel"},
    )
    assert blocked_guest.status_code == 429

    for _ in range(5):
        bad_link = client.post(
            "/api/v1/auth/link",
            headers={"X-Real-IP": "203.0.113.20", "X-Forwarded-For": "198.51.100.9"},
            json={"code": "00000000", "device_id": "link-phone", "device_model": "Pixel"},
        )
        assert bad_link.status_code == 400
    blocked_link = client.post(
        "/api/v1/auth/link",
        headers={"X-Real-IP": "203.0.113.20", "X-Forwarded-For": "198.51.100.8"},
        json={"code": "00000000", "device_id": "link-phone", "device_model": "Pixel"},
    )
    assert blocked_link.status_code == 429


def test_concurrent_failed_logins_cannot_bypass_rate_limit(client):
    _create_user(client, "burst-user")

    def fail(_index: int):
        return client.post(
            "/api/v1/auth/login",
            headers={"X-Real-IP": "203.0.113.88", "X-Forwarded-For": "198.51.100.8"},
            json={"username": "burst-user", "password": "wrong", "device_id": "burst-phone", "device_model": "Pixel"},
        )

    with ThreadPoolExecutor(max_workers=16) as pool:
        responses = list(pool.map(fail, range(16)))
    statuses = [item.status_code for item in responses]
    assert statuses.count(401) == 10, statuses
    assert statuses.count(429) == 6, statuses
    blocked = fail(99)
    assert blocked.status_code == 429


def test_link_code_cannot_be_used_twice(client):
    _create_user(client, "link-owner", max_devices=3)
    owner = _login(client, "link-owner", "owner-phone")
    created = client.post(
        "/api/v1/account/device-code",
        headers={"Authorization": "Bearer " + owner["access_token"]},
    )
    assert created.status_code == 200, created.text
    code = created.json()["code"]
    first = client.post(
        "/api/v1/auth/link",
        json={"code": code, "device_id": "second-phone", "device_model": "Pixel"},
    )
    assert first.status_code == 200, first.text
    second = client.post(
        "/api/v1/auth/link",
        json={"code": code, "device_id": "third-phone", "device_model": "Pixel"},
    )
    assert second.status_code == 400

    created_again = client.post(
        "/api/v1/account/device-code",
        headers={"Authorization": "Bearer " + owner["access_token"]},
    )
    assert created_again.status_code == 200, created_again.text
    race_code = created_again.json()["code"]

    def redeem(device: str):
        return client.post(
            "/api/v1/auth/link",
            json={"code": race_code, "device_id": device, "device_model": "Pixel"},
        )

    with ThreadPoolExecutor(max_workers=2) as pool:
        raced = list(pool.map(redeem, ("race-a", "race-b")))
    statuses = sorted(item.status_code for item in raced)
    assert statuses == [200, 400], [item.text for item in raced]


def test_subscription_import_rejects_ssrf_targets(client):
    headers = admin_headers(client)
    for url in (
        "http://127.0.0.1/latest",
        "http://169.254.169.254/latest/meta-data",
        "http://10.0.0.8/sub",
        "http://192.168.1.20/sub",
        "http://[::1]/latest",
        "http://[::ffff:127.0.0.1]/latest",
        "file:///etc/passwd",
        "ftp://example.com/sub",
    ):
        response = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": url, "name": "bad"})
        assert response.status_code == 400, url


def test_subscription_import_rejects_redirect_to_private_address(client):
    import asyncio

    import httpx
    from app.subscriptions import fetch_text

    fetched: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        fetched.append(str(request.url))
        if request.url.host == "1.1.1.1":
            target = "http://169.254.169.254/latest/meta-data" if request.url.path.endswith("/meta") else "http://127.0.0.1/latest"
            return httpx.Response(302, headers={"location": target})
        raise AssertionError(f"redirect target was fetched: {request.url}")

    transport = httpx.MockTransport(handler)

    async def reject(url: str) -> None:
        try:
            await fetch_text(url, transport=transport)
        except ValueError:
            return
        raise AssertionError(f"redirect was accepted: {url}")

    asyncio.run(reject("https://1.1.1.1/sub"))
    asyncio.run(reject("https://1.1.1.1/meta"))
    assert fetched == ["https://1.1.1.1/sub", "https://1.1.1.1/meta"]

    headers = admin_headers(client)
    blocked = client.post(
        "/api/v1/admin/servers/import-url",
        headers=headers,
        json={"url": "http://127.0.0.1/latest", "name": "redirect"},
    )
    assert blocked.status_code == 400


def test_admin_token_dies_after_password_change(client):
    headers = admin_headers(client)
    changed = client.post(
        "/api/v1/admin/password",
        headers=headers,
        json={"current_password": "admin-pass", "new_password": "new-admin-pass"},
    )
    assert changed.status_code == 200, changed.text
    stale = client.get("/api/v1/admin/stats", headers=headers)
    assert stale.status_code == 401
    fresh = {"Authorization": "Bearer " + changed.json()["access_token"]}
    assert client.get("/api/v1/admin/stats", headers=fresh).status_code == 200


def test_delete_referrer_succeeds(client):
    headers = admin_headers(client)
    owner = _create_user(client, "referrer")
    child = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "referred", "password": "123456", "expiry_days": 10, "unlimited": True, "max_devices": 1},
    )
    assert child.status_code == 200, child.text
    login = client.post(
        "/api/v1/auth/login",
        json={
            "username": "referred",
            "password": "123456",
            "device_id": "child-phone",
            "device_model": "Pixel",
            "referral_code": owner["referral_code"],
        },
    )
    assert login.status_code == 200, login.text
    assert login.json()["account"]["referred"] is True
    deleted = client.delete(f"/api/v1/admin/users/{owner['id']}", headers=headers)
    assert deleted.status_code == 200, deleted.text
    remaining = client.get("/api/v1/account", headers={"Authorization": "Bearer " + login.json()["access_token"]})
    assert remaining.status_code == 200
    assert remaining.json()["referred"] is False
