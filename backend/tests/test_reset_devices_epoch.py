from __future__ import annotations

from tests.conftest import admin_headers


def _create_user(client, username: str) -> dict:
    response = client.post(
        "/api/v1/admin/users",
        headers=admin_headers(client),
        json={"username": username, "password": "123456", "expiry_days": 30, "unlimited": True, "max_devices": 2},
    )
    assert response.status_code == 200, response.text
    return response.json()


def test_reset_devices_bumps_traffic_reset_epoch_and_old_bytes_are_not_recharged(client):
    user = _create_user(client, "device-reset-user")
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "device-reset-user", "password": "123456", "device_fingerprint": "reset-phone", "device_model": "Phone"},
    )
    assert login.status_code == 200, login.text
    body = login.json()
    headers = {"Authorization": "Bearer " + body["access_token"]}
    device_id = body.get("device_id") or "reset-phone"

    first = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={"device_id": device_id, "upload_bytes": 3_000, "download_bytes": 7_000, "traffic_reset_epoch": 0},
    )
    assert first.status_code == 200, first.text
    assert first.json()["account"]["used_bytes"] == 10_000
    assert first.json()["traffic_reset_epoch"] == 0

    reset = client.post(f"/api/v1/admin/users/{user['id']}/reset-devices", headers=admin_headers(client))
    assert reset.status_code == 200, reset.text
    assert reset.json()["bound_devices"] == 0
    assert reset.json()["traffic_reset_epoch"] == 1
    # Device reset must not wipe the already-counted usage.
    assert reset.json()["used_bytes"] == 10_000

    # Old session is rejected because its device row is gone.
    stale = client.post(
        "/api/v1/devices/heartbeat",
        headers=headers,
        json={"device_id": device_id, "upload_bytes": 3_000, "download_bytes": 7_000, "traffic_reset_epoch": 0},
    )
    assert stale.status_code == 401, stale.text

    again = client.post(
        "/api/v1/auth/login",
        json={"username": "device-reset-user", "password": "123456", "device_fingerprint": "reset-phone", "device_model": "Phone"},
    )
    assert again.status_code == 200, again.text
    again_body = again.json()
    assert again_body["account"]["traffic_reset_epoch"] == 1
    new_headers = {"Authorization": "Bearer " + again_body["access_token"]}
    new_device = again_body.get("device_id") or "reset-phone"

    # A client that has not yet learned the new epoch re-sends its old lifetime totals.
    replay = client.post(
        "/api/v1/devices/heartbeat",
        headers=new_headers,
        json={"device_id": new_device, "upload_bytes": 3_000, "download_bytes": 7_000, "traffic_reset_epoch": 0},
    )
    assert replay.status_code == 200, replay.text
    assert replay.json()["account"]["used_bytes"] == 10_000
    assert replay.json()["traffic_reset_epoch"] == 1
