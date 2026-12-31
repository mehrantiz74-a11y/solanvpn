from __future__ import annotations

import sqlite3

from app.database import guest_label
from app.ratelimit import RateLimiter
from tests.conftest import admin_headers


def _guest(client, fingerprint, model="Pixel 7"):
    response = client.post(
        "/api/v1/auth/guest",
        json={"device_fingerprint": fingerprint, "device_model": model, "os_version": "14", "app_version": "2.0.10"},
    )
    assert response.status_code == 200, response.text
    return response.json()


def _users(client):
    response = client.get("/api/v1/admin/users", headers=admin_headers(client))
    assert response.status_code == 200, response.text
    return response.json()["users"]


def test_guest_label_uses_persian_digits():
    assert guest_label(1) == "مهمان ۱"
    assert guest_label(12) == "مهمان ۱۲"


def test_new_guests_get_sequential_persian_names(client):
    first = _guest(client, "fp-guest-a")
    second = _guest(client, "fp-guest-b")
    third = _guest(client, "fp-guest-c")
    assert first["account"]["username"] == "مهمان ۱"
    assert second["account"]["username"] == "مهمان ۲"
    assert third["account"]["username"] == "مهمان ۳"
    # Same phone logging in again keeps its name and does not consume a new number.
    again = _guest(client, "fp-guest-b")
    assert again["account"]["username"] == "مهمان ۲"
    fourth = _guest(client, "fp-guest-d")
    assert fourth["account"]["username"] == "مهمان ۴"


def test_guest_number_skips_a_name_taken_by_a_normal_user(client):
    created = client.post(
        "/api/v1/admin/users",
        headers=admin_headers(client),
        json={"username": "مهمان ۱", "password": "pw-123456", "expiry_days": 30, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    guest = _guest(client, "fp-guest-skip")
    assert guest["account"]["username"] == "مهمان ۲"


def _insert_legacy_guest(db_path, user_id, username, created_at):
    with sqlite3.connect(db_path) as db:
        db.execute(
            "INSERT INTO users (id, username, password_hash, expires_at, traffic_limit_bytes, used_bytes, "
            "traffic_reset_epoch, max_devices, is_active, is_guest, masked_ip, note, subscription_key, "
            "referral_code, created_at) VALUES (?, ?, 'x', NULL, 1000, 0, 0, 1, 1, 1, '', '', '', '', ?)",
            (user_id, username, created_at),
        )
        db.execute(
            "INSERT INTO guest_device_grants (device_fingerprint, user_id, created_at) VALUES (?, ?, ?)",
            ("fp-" + username, user_id, created_at),
        )


def test_existing_guests_are_numbered_in_creation_order_without_renaming(client):
    db_path = client.app.state.settings.db_path
    _insert_legacy_guest(db_path, 501, "guest-bbbb", "2026-12-24 10:00:00")
    _insert_legacy_guest(db_path, 502, "guest-aaaa", "2026-12-23 10:00:00")
    # Startup migration runs on every start; run it again through init_models.
    import asyncio

    from app.database import init_models

    asyncio.run(init_models(client.app.state.engine))
    with sqlite3.connect(db_path) as db:
        rows = dict(db.execute("SELECT username, guest_number FROM users WHERE username LIKE 'guest-%'").fetchall())
    assert rows == {"guest-aaaa": 1, "guest-bbbb": 2}
    # Running it again changes nothing.
    asyncio.run(init_models(client.app.state.engine))
    with sqlite3.connect(db_path) as db:
        rows = dict(db.execute("SELECT username, guest_number FROM users WHERE username LIKE 'guest-%'").fetchall())
    assert rows == {"guest-aaaa": 1, "guest-bbbb": 2}

    users = {u["username"]: u for u in _users(client)}
    assert users["guest-aaaa"]["display_name"] == "مهمان ۱"
    assert users["guest-bbbb"]["display_name"] == "مهمان ۲"
    # The stored username (what the phone knows) is unchanged.
    assert users["guest-aaaa"]["username"] == "guest-aaaa"

    # A returning legacy guest still logs in by fingerprint and keeps its stored username,
    # so the phone's usage ledger is not treated as a different account.
    again = _guest(client, "fp-guest-aaaa")
    assert again["account"]["username"] == "guest-aaaa"

    # The next new guest continues after the existing ones.
    fresh = _guest(client, "fp-guest-new")
    assert fresh["account"]["username"] == "مهمان ۳"


def test_reports_from_legacy_guest_show_guest_number(client):
    db_path = client.app.state.settings.db_path
    _insert_legacy_guest(db_path, 601, "guest-cccc", "2026-12-23 10:00:00")
    import asyncio

    from app.database import init_models

    asyncio.run(init_models(client.app.state.engine))
    sent = client.post(
        "/api/v1/reports",
        json={"report_type": "manual", "summary": "test", "logs": "log", "username": "guest-cccc"},
    )
    assert sent.status_code == 200, sent.text
    reports = client.get("/api/v1/admin/reports", headers=admin_headers(client)).json()["reports"]
    assert reports[0]["username"] == "مهمان ۱"


def test_password_change_rotates_subscription_key(client):
    headers = admin_headers(client)
    user = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "rotate-me", "password": "old-pass", "expiry_days": 30, "unlimited": True, "max_devices": 2},
    ).json()
    unchanged = client.put(f"/api/v1/admin/users/{user['id']}", headers=headers, json={"note": "x"}).json()
    assert unchanged["subscription_key"] == user["subscription_key"]
    changed = client.put(f"/api/v1/admin/users/{user['id']}", headers=headers, json={"password": "new-pass"}).json()
    assert changed["subscription_key"] != user["subscription_key"]
    old = client.post(
        "/api/v1/auth/key",
        json={"subscription_key": user["subscription_key"], "device_fingerprint": "k1", "device_model": "Phone"},
    )
    assert old.status_code == 401


def test_rate_limiter_sweeps_stale_keys():
    limiter = RateLimiter()
    for i in range(50):
        assert limiter.allow(f"login:user{i}", 5, 0.05)
    assert len(limiter._hits) == 50
    import time

    time.sleep(0.08)
    limiter._next_sweep = 0.0
    assert limiter.allow("login:fresh", 5, 0.05)
    assert set(limiter._hits) == {"login:fresh"}
    # Limits still apply after a sweep.
    assert limiter.allow("k", 1, 600)
    assert not limiter.allow("k", 1, 600)
