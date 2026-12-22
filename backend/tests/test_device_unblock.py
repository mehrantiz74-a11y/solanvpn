from __future__ import annotations

from tests.conftest import admin_headers


def _login(client, username: str, password: str, device_id: str) -> dict[str, str]:
    response = client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": password, "device_id": device_id, "device_model": "Pixel"},
    )
    assert response.status_code == 200, response.text
    return {"Authorization": f"Bearer {response.json()['access_token']}"}


def _create_user(client, headers, username: str, max_devices: int = 2) -> None:
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={
            "username": username,
            "password": "123456",
            "expiry_days": 20,
            "unlimited": True,
            "max_devices": max_devices,
        },
    )
    assert created.status_code == 200, created.text


def test_user_can_kick_and_unblock_own_device(client):
    headers = admin_headers(client)
    _create_user(client, headers, "owner", max_devices=2)
    owner = _login(client, "owner", "123456", "owner-phone")
    second = _login(client, "owner", "123456", "owner-tablet")
    devices = client.get("/api/v1/account/devices", headers=owner).json()["devices"]
    tablet = next(item for item in devices if item["device_id"] == "owner-tablet")
    assert tablet["is_active"] is True

    kicked = client.post(f"/api/v1/account/devices/{tablet['id']}/revoke", headers=owner)
    assert kicked.status_code == 200, kicked.text
    blocked = client.post(
        "/api/v1/devices/heartbeat",
        headers=second,
        json={"device_id": "owner-tablet", "upload_bytes": 0, "download_bytes": 0},
    )
    assert blocked.status_code == 401
    denied = client.post(
        "/api/v1/auth/login",
        json={"username": "owner", "password": "123456", "device_id": "owner-tablet", "device_model": "Pixel"},
    )
    assert denied.status_code == 403
    assert "مسدود" in denied.json()["detail"]
    listed = client.get("/api/v1/account/devices", headers=owner).json()["devices"]
    blocked_row = next(item for item in listed if item["id"] == tablet["id"])
    assert blocked_row["is_active"] is False

    restored = client.post(f"/api/v1/subscription/devices/{tablet['id']}/unblock", headers=owner)
    assert restored.status_code == 200, restored.text
    assert restored.json()["device"]["is_active"] is True
    again = _login(client, "owner", "123456", "owner-tablet")
    beat = client.post(
        "/api/v1/devices/heartbeat",
        headers=again,
        json={"device_id": "owner-tablet", "upload_bytes": 10, "download_bytes": 10},
    )
    assert beat.status_code == 200, beat.text


def test_user_cannot_unblock_another_users_device_and_admin_can(client):
    headers = admin_headers(client)
    _create_user(client, headers, "alpha", max_devices=1)
    _create_user(client, headers, "beta", max_devices=1)
    alpha = _login(client, "alpha", "123456", "alpha-phone")
    beta = _login(client, "beta", "123456", "beta-phone")
    beta_devices = client.get("/api/v1/account/devices", headers=beta).json()["devices"]
    beta_device = beta_devices[0]

    admin_devices = client.get("/api/v1/admin/devices", headers=headers).json()["devices"]
    target = next(item for item in admin_devices if item["device_id"] == "beta-phone")
    assert client.post(f"/api/v1/admin/devices/{target['id']}/revoke", headers=headers).status_code == 200
    assert client.post(
        "/api/v1/devices/heartbeat",
        headers=beta,
        json={"device_id": "beta-phone", "upload_bytes": 0, "download_bytes": 0},
    ).status_code == 401
    denied = client.post(
        "/api/v1/auth/login",
        json={"username": "beta", "password": "123456", "device_id": "beta-phone", "device_model": "Pixel"},
    )
    assert denied.status_code == 403
    assert "مسدود" in denied.json()["detail"]

    stolen = client.post(f"/api/v1/account/devices/{beta_device['id']}/unblock", headers=alpha)
    assert stolen.status_code == 404
    anonymous = client.post(f"/api/v1/admin/devices/{target['id']}/unblock")
    assert anonymous.status_code == 401
    user_admin = client.post(f"/api/v1/admin/devices/{target['id']}/unblock", headers=alpha)
    assert user_admin.status_code in {401, 403}

    unblocked = client.post(f"/api/v1/admin/devices/{target['id']}/unblock", headers=headers)
    assert unblocked.status_code == 200, unblocked.text
    beta_again = _login(client, "beta", "123456", "beta-phone")
    beat = client.post(
        "/api/v1/devices/heartbeat",
        headers=beta_again,
        json={"device_id": "beta-phone", "upload_bytes": 4, "download_bytes": 4},
    )
    assert beat.status_code == 200, beat.text


def test_unblock_respects_max_devices(client):
    headers = admin_headers(client)
    _create_user(client, headers, "solo", max_devices=1)
    first = _login(client, "solo", "123456", "solo-one")
    devices = client.get("/api/v1/account/devices", headers=first).json()["devices"]
    device_id = devices[0]["id"]
    assert client.post(f"/api/v1/account/devices/{device_id}/revoke", headers=first).status_code == 200
    replacement = _login(client, "solo", "123456", "solo-two")
    blocked = client.post(f"/api/v1/account/devices/{device_id}/unblock", headers=replacement)
    assert blocked.status_code == 403
    assert "سقف" in blocked.json()["detail"]
