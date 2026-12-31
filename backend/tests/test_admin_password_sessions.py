from __future__ import annotations

import sqlite3

import pytest

from app.security import create_token
from tests.conftest import admin_headers


def _create(client, username):
    response = client.post(
        "/api/v1/admin/users",
        headers=admin_headers(client),
        json={"username": username, "password": "old-pass", "expiry_days": 30, "unlimited": True, "max_devices": 3},
    )
    assert response.status_code == 200, response.text
    return response.json()


def _login(client, username, phone="phone-one", password="old-pass"):
    response = client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": password, "device_fingerprint": phone, "device_model": "Phone"},
    )
    assert response.status_code == 200, response.text
    return {"Authorization": "Bearer " + response.json()["access_token"]}


def _update(client, user, data):
    response = client.put(f"/api/v1/admin/users/{user['id']}", headers=admin_headers(client), json=data)
    assert response.status_code == 200, response.text
    return response.json()


def _status(client, headers):
    return client.get("/api/v1/account", headers=headers).status_code


def _legacy(client, user, device_id):
    token = create_token(
        secret=client.app.state.settings.secret_key,
        subject=str(user["id"]),
        role="user",
        username=user["username"],
        device_id=device_id,
    )
    return {"Authorization": "Bearer " + token}


def _schema(client):
    with sqlite3.connect(client.app.state.settings.db_path) as db:
        return db.execute("SELECT type, name, sql FROM sqlite_master ORDER BY type, name").fetchall()


def test_admin_password_change_revokes_all_existing_user_sessions(client):
    user = _create(client, "password-user")
    other = _create(client, "unaffected-user")
    first = _login(client, "password-user", "phone-one")
    second = _login(client, "password-user", "phone-two")
    unaffected = _login(client, other["username"], "phone-three")
    legacy = _legacy(client, user, "phone-one")

    report = {"device_id": "phone-one", "upload_bytes": 100, "download_bytes": 200, "traffic_reset_epoch": 0}
    beat = client.post("/api/v1/devices/heartbeat", headers=first, json=report)
    assert beat.status_code == 200, beat.text
    code = client.post("/api/v1/devices/link-code", headers=first)
    assert code.status_code == 200, code.text
    assert _status(client, legacy) == 200
    before_schema = _schema(client)

    changed = _update(client, user, {"password": "new-pass", "note": "password changed"})
    assert changed["traffic_reset_epoch"] == 1
    assert changed["used_bytes"] == 300
    assert changed["note"] == "password changed"

    for headers in (first, second, legacy):
        assert _status(client, headers) == 401
    assert client.post("/api/v1/devices/heartbeat", headers=first, json=report).status_code == 401
    linked = client.post(
        "/api/v1/auth/link",
        json={"code": code.json()["code"], "device_fingerprint": "linked-phone", "device_model": "Phone"},
    )
    assert linked.status_code == 400, linked.text
    assert _status(client, unaffected) == 200

    old_login = client.post(
        "/api/v1/auth/login",
        json={"username": "password-user", "password": "old-pass", "device_fingerprint": "phone-one", "device_model": "Phone"},
    )
    assert old_login.status_code == 401

    fresh = _login(client, "password-user", "phone-one", "new-pass")
    assert _status(client, fresh) == 200
    # Signing in again on the same device must not revive an older token.
    assert _status(client, first) == 401
    assert _status(client, legacy) == 401

    replay = client.post("/api/v1/devices/heartbeat", headers=fresh, json=report)
    assert replay.status_code == 200, replay.text
    assert replay.json()["account"]["used_bytes"] == 300

    _update(client, user, {"password": "third-pass"})
    assert _status(client, fresh) == 401
    assert _status(client, _login(client, "password-user", "phone-one", "third-pass")) == 200
    assert _schema(client) == before_schema


@pytest.mark.parametrize("changes", [
    {"note": "no password change"},
    {"password": None, "expiry_days": 10},
])
def test_admin_update_without_password_keeps_existing_sessions(client, changes):
    user = _create(client, "unchanged-password-user")
    headers = _login(client, "unchanged-password-user")
    legacy = _legacy(client, user, "phone-one")
    updated = _update(client, user, changes)
    assert updated["traffic_reset_epoch"] == 0
    assert _status(client, headers) == 200
    assert _status(client, legacy) == 200


def test_other_login_methods_work_after_admin_password_change(client):
    user = _create(client, "alternate-login-user")
    # Change the password even before any device has signed in.
    changed = _update(client, user, {"password": "new-pass"})
    # The old subscription key is retired by the password change...
    old_key_login = client.post(
        "/api/v1/auth/key",
        json={"subscription_key": user["subscription_key"], "device_fingerprint": "key-phone", "device_model": "Phone"},
    )
    assert old_key_login.status_code == 401, old_key_login.text
    # ...and the newly issued key still works.
    assert changed["subscription_key"] and changed["subscription_key"] != user["subscription_key"]
    key_login = client.post(
        "/api/v1/auth/key",
        json={"subscription_key": changed["subscription_key"], "device_fingerprint": "key-phone", "device_model": "Phone"},
    )
    assert key_login.status_code == 200, key_login.text
    key_headers = {"Authorization": "Bearer " + key_login.json()["access_token"]}
    assert _status(client, key_headers) == 200

    code = client.post("/api/v1/devices/link-code", headers=key_headers)
    assert code.status_code == 200, code.text
    linked = client.post(
        "/api/v1/auth/link",
        json={"code": code.json()["code"], "device_fingerprint": "linked-phone", "device_model": "Phone"},
    )
    assert linked.status_code == 200, linked.text
    linked_headers = {"Authorization": "Bearer " + linked.json()["access_token"]}
    assert _status(client, linked_headers) == 200

    _update(client, user, {"password": "third-pass"})
    assert _status(client, key_headers) == 401
    assert _status(client, linked_headers) == 401
