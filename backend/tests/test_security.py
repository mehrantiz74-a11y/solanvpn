from __future__ import annotations

from tests.conftest import admin_headers


ADMIN_PATHS = [
    ("GET", "/api/v1/admin/stats"),
    ("GET", "/api/v1/admin/users"),
    ("GET", "/api/v1/admin/servers"),
    ("DELETE", "/api/v1/admin/servers"),
    ("GET", "/api/v1/admin/settings"),
    ("GET", "/api/v1/admin/reports"),
    ("DELETE", "/api/v1/admin/reports"),
    ("GET", "/api/v1/admin/dns"),
    ("POST", "/api/v1/admin/devices/1/unblock"),
]


def _user_token(client) -> str:
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "secuser", "password": "123456", "expiry_days": 10, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "secuser", "password": "123456", "device_id": "sec-device", "device_model": "Pixel"},
    )
    assert login.status_code == 200, login.text
    return login.json()["access_token"]


def test_admin_endpoints_reject_anonymous_and_user_tokens(client):
    token = _user_token(client)
    user_headers = {"Authorization": f"Bearer {token}"}
    for method, path in ADMIN_PATHS:
        anonymous = client.request(method, path)
        assert anonymous.status_code == 401, path
        rejected = client.request(method, path, headers=user_headers)
        assert rejected.status_code in {401, 403}, path
        assert rejected.status_code == 403, path


def test_security_headers_are_present(client):
    response = client.get("/api/v1/health")
    assert response.headers["x-content-type-options"] == "nosniff"
    assert response.headers["x-frame-options"] == "DENY"
    assert response.headers["referrer-policy"] == "no-referrer"
    page = client.get("/admin")
    assert page.status_code == 200
    assert page.headers["x-frame-options"] == "DENY"


def test_admin_login_subscription_and_reports_are_rate_limited(client):
    for _ in range(8):
        failed = client.post("/api/v1/admin/login", json={"username": "admin", "password": "wrong-password"})
        assert failed.status_code == 401
    blocked = client.post("/api/v1/admin/login", json={"username": "admin", "password": "wrong-password"})
    assert blocked.status_code == 429

    for _ in range(12):
        failed = client.post(
            "/api/v1/auth/key",
            json={"subscription_key": "SLN-NOT-A-REAL-KEY", "device_id": "d1", "device_model": "Pixel"},
        )
        assert failed.status_code == 401
    blocked_key = client.post(
        "/api/v1/auth/key",
        json={"subscription_key": "SLN-NOT-A-REAL-KEY", "device_id": "d1", "device_model": "Pixel"},
    )
    assert blocked_key.status_code == 429

    for index in range(20):
        posted = client.post(
            "/api/v1/reports",
            json={"report_type": "crash", "summary": f"safe report {index}", "logs": "token=hidden"},
        )
        assert posted.status_code == 200, posted.text
    blocked_report = client.post(
        "/api/v1/reports",
        json={"report_type": "crash", "summary": "one too many", "logs": "token=hidden"},
    )
    assert blocked_report.status_code == 429


def test_admin_login_rejects_oversized_credentials(client):
    response = client.post("/api/v1/admin/login", json={"username": "a" * 80, "password": "x"})
    assert response.status_code == 422
