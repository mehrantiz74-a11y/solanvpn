from __future__ import annotations

import sqlite3
import threading
import time

from tests.conftest import admin_headers


def _create_user(client, headers, username: str, max_devices: int = 2) -> None:
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": username, "password": "123456", "expiry_days": 20, "unlimited": True, "max_devices": max_devices},
    )
    assert created.status_code == 200, created.text


def _login(client, username: str, password: str, device_id: str):
    return client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": password, "device_id": device_id, "device_model": "Pixel"},
    )


def test_admin_unblock_does_not_count_as_a_visit(client, tmp_path):
    headers = admin_headers(client)
    _create_user(client, headers, "visituser", max_devices=1)
    assert _login(client, "visituser", "123456", "visit-phone").status_code == 200
    devices = client.get("/api/v1/admin/devices", headers=headers).json()["devices"]
    target = next(item for item in devices if item["device_id"] == "visit-phone")
    assert client.post(f"/api/v1/admin/devices/{target['id']}/revoke", headers=headers).status_code == 200

    db = sqlite3.connect(tmp_path / "test.db")
    old = "2026-01-01 00:00:00.000000"
    db.execute("UPDATE devices SET last_seen = ?, last_heartbeat_at = NULL, last_traffic_at = NULL WHERE id = ?", (old, target["id"]))
    db.commit()

    unblocked = client.post(f"/api/v1/admin/devices/{target['id']}/unblock", headers=headers)
    assert unblocked.status_code == 200, unblocked.text
    row = db.execute("SELECT is_revoked, last_seen FROM devices WHERE id = ?", (target["id"],)).fetchone()
    db.close()
    assert row[0] == 0
    assert str(row[1]).startswith("2026-01-01"), row


def test_bcrypt_runs_off_the_event_loop(client, monkeypatch):
    import app.routers.mobile as mobile
    import app.routers.admin as admin

    seen: list[str] = []
    real_verify = mobile.verify_password

    def spy(password, password_hash):
        seen.append(threading.current_thread().name)
        return real_verify(password, password_hash)

    monkeypatch.setattr(mobile, "verify_password", spy)
    monkeypatch.setattr(admin, "verify_password", spy)
    headers = admin_headers(client)
    _create_user(client, headers, "threaduser")
    assert _login(client, "threaduser", "123456", "thread-phone").status_code == 200
    assert _login(client, "threaduser", "wrong-pass", "thread-phone").status_code == 401
    assert len(seen) >= 2
    assert all(name != "MainThread" for name in seen), seen


def test_slow_password_check_does_not_block_other_requests(client):
    # While one login is hashing, a cheap request must still be answered quickly.
    headers = admin_headers(client)
    _create_user(client, headers, "slowuser")
    result: dict = {}

    def do_login():
        result["status"] = _login(client, "slowuser", "123456", "slow-phone").status_code

    t = threading.Thread(target=do_login)
    t.start()
    started = time.perf_counter()
    health = client.get("/api/v1/admin/users", headers=headers)
    elapsed = time.perf_counter() - started
    t.join()
    assert health.status_code == 200
    assert result["status"] == 200
    assert elapsed < 5
