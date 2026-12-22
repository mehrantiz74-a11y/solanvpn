from tests.conftest import admin_headers


def _login(client, username: str, limit_gb: float):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={
            "username": username,
            "password": "123456",
            "expiry_days": 10,
            "unlimited": False,
            "traffic_limit_gb": limit_gb,
            "max_devices": 1,
        },
    )
    assert created.status_code == 200, created.text
    auth = client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": "123456", "device_id": "usage-phone", "device_model": "Galaxy A53"},
    )
    assert auth.status_code == 200, auth.text
    return {"Authorization": "Bearer " + auth.json()["access_token"]}


def test_heartbeat_counts_only_positive_deltas_and_keeps_offline_gap(client):
    auth = _login(client, "usage-delta", 2)
    first = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "usage-phone", "device_model": "Galaxy A53", "upload_bytes": 1_000, "download_bytes": 2_000},
    )
    assert first.status_code == 200, first.text
    assert first.json()["account"]["used_bytes"] == 3_000
    repeat = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "usage-phone", "upload_bytes": 1_000, "download_bytes": 2_000},
    )
    assert repeat.json()["account"]["used_bytes"] == 3_000
    # A later report includes bytes that could not be flushed while offline.
    later = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "usage-phone", "upload_bytes": 1_500, "download_bytes": 2_800},
    )
    assert later.json()["account"]["used_bytes"] == 4_300
    assert later.json()["account"]["traffic_limit_bytes"] == 2 * (1024 ** 3)


def test_quota_exhaustion_marks_limited_and_asks_client_to_disconnect(client):
    auth = _login(client, "usage-quota", 1)
    limit = 1024 ** 3
    beat = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "usage-phone", "upload_bytes": limit, "download_bytes": 0},
    )
    assert beat.status_code == 200, beat.text
    body = beat.json()
    assert body["account"]["used_bytes"] == limit
    assert body["account"]["status"] == "limited"
    assert body["account"]["is_active"] is False
    assert body["quota_exhausted"] is True
    assert body["disconnect"] is True
    again = client.post(
        "/api/v1/devices/heartbeat",
        headers=auth,
        json={"device_id": "usage-phone", "upload_bytes": limit, "download_bytes": 50},
    )
    assert again.json()["account"]["used_bytes"] == limit + 50
    assert again.json()["disconnect"] is True
