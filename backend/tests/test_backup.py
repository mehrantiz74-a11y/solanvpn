from __future__ import annotations

import io
import json
import os
import sqlite3
import stat
import zipfile
from dataclasses import replace
from pathlib import Path

from tests.conftest import admin_headers

VLESS = (
    "vless://8c1d2e3f-4a5b-6c7d-8e9f-0a1b2c3d4e5f@fi.example.com:443"
    "?encryption=none&security=reality&type=tcp&flow=xtls-rprx-vision#Finland"
)


def _user_headers(client) -> dict[str, str]:
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "backup-user", "password": "123456", "expiry_days": 10, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    login = client.post(
        "/api/v1/auth/login",
        json={"username": "backup-user", "password": "123456", "device_id": "backup-phone", "device_model": "Pixel"},
    )
    assert login.status_code == 200, login.text
    return {"Authorization": f"Bearer {login.json()['access_token']}"}


def _zip_bytes(members: dict[str, bytes]) -> bytes:
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as zipped:
        for name, payload in members.items():
            zipped.writestr(name, payload)
    return buffer.getvalue()


def _live_usernames(client) -> set[str]:
    rows = client.get("/api/v1/admin/users", headers=admin_headers(client)).json()["users"]
    return {row["username"] for row in rows}


def test_backup_endpoints_require_admin(client):
    user_headers = _user_headers(client)
    assert client.get("/api/v1/admin/backup/download").status_code == 401
    assert client.post("/api/v1/admin/backup/restore").status_code == 401
    assert client.get("/api/v1/admin/backup/download", headers=user_headers).status_code == 403
    denied = client.post(
        "/api/v1/admin/backup/restore",
        headers=user_headers,
        files={"file": ("backup.zip", _zip_bytes({"solanvpn.db": b"nope"}), "application/zip")},
    )
    assert denied.status_code == 403


def test_backup_download_zip_contents(client):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "zip-user", "password": "123456", "expiry_days": 5, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    response = client.get("/api/v1/admin/backup/download", headers=headers)
    assert response.status_code == 200, response.text
    assert response.headers["content-type"].startswith("application/zip")
    assert response.headers["cache-control"] == "no-store"
    disposition = response.headers["content-disposition"]
    assert "attachment;" in disposition
    assert "solanvpn-backup-" in disposition
    assert disposition.endswith('.zip"')
    with zipfile.ZipFile(io.BytesIO(response.content)) as zipped:
        assert set(zipped.namelist()) == {"solanvpn.db", "backup_meta.json"}
        meta = json.loads(zipped.read("backup_meta.json"))
        db_bytes = zipped.read("solanvpn.db")
    assert meta["format_version"] == 1
    assert meta["app_version"]
    assert meta["created_at"].endswith("Z")
    assert meta["jwt_secret"] == "test-secret"
    assert meta["users"] >= 1
    assert meta["admins"] >= 1
    assert meta["servers"] >= 0
    db_path = Path(client.app.state.settings.db_path).parent / "downloaded.db"
    db_path.write_bytes(db_bytes)
    conn = sqlite3.connect(db_path)
    try:
        assert conn.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
        names = {row[0] for row in conn.execute("SELECT username FROM users")}
    finally:
        conn.close()
    assert "zip-user" in names


def test_restore_replaces_rows_and_updates_env(client, tmp_path, monkeypatch):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "keep-me", "password": "123456", "expiry_days": 9, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    server = client.post(
        "/api/v1/admin/servers",
        headers=headers,
        json={"name": "Finland", "config_uri": VLESS, "country_code": "FI", "is_recommended": True},
    )
    assert server.status_code == 200, server.text
    user_login = client.post(
        "/api/v1/auth/login",
        json={"username": "keep-me", "password": "123456", "device_id": "keep-phone", "device_model": "Pixel"},
    )
    assert user_login.status_code == 200, user_login.text
    user_token = user_login.json()["access_token"]

    downloaded = client.get("/api/v1/admin/backup/download", headers=headers)
    assert downloaded.status_code == 200
    archive = downloaded.content

    removed = client.delete(f"/api/v1/admin/users/{created.json()['id']}", headers=headers)
    assert removed.status_code == 200, removed.text
    wiped = client.delete("/api/v1/admin/servers", headers=headers)
    assert wiped.status_code == 200, wiped.text
    assert "keep-me" not in _live_usernames(client)

    env_path = tmp_path / "panel.env"
    env_path.write_text("KEEP_ME=1\nJWT_SECRET=old-secret\nSOLAN_ADMIN_USERNAME=admin\n", encoding="utf-8")
    os.chmod(env_path, 0o600)
    monkeypatch.setenv("SOLAN_ENV_FILE", str(env_path))

    restored = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("solanvpn-backup.zip", archive, "application/zip")},
    )
    assert restored.status_code == 200, restored.text
    body = restored.json()
    assert body["ok"] is True
    assert body["restored_users"] >= 1
    assert body["restored_servers"] >= 1
    assert body["restored_admins"] >= 1
    assert body["jwt_secret_updated"] is True
    assert body["relogin_required"] is True

    fresh = admin_headers(client)
    assert "keep-me" in _live_usernames(client)
    servers = client.get("/api/v1/admin/servers", headers=fresh).json()["servers"]
    assert any(row["name"] == "Finland" for row in servers)
    account = client.get("/api/v1/account", headers={"Authorization": f"Bearer {user_token}"})
    assert account.status_code == 200, account.text

    text = env_path.read_text(encoding="utf-8")
    assert "KEEP_ME=1" in text
    assert "SOLAN_ADMIN_USERNAME=admin" in text
    assert "JWT_SECRET=test-secret" in text
    assert "SOLAN_JWT_SECRET=test-secret" in text
    assert stat.S_IMODE(env_path.stat().st_mode) == 0o600
    backups = list(Path(client.app.state.settings.db_path).parent.glob("*.pre-restore-*.bak"))
    assert backups

    client.app.state.settings = replace(client.app.state.settings, secret_key="temporary-secret")
    assert client.get("/api/v1/account", headers={"Authorization": f"Bearer {user_token}"}).status_code == 401
    migrated = client.post(
        "/api/v1/admin/backup/restore",
        headers=admin_headers(client),
        files={"file": ("solanvpn-backup.zip", archive, "application/zip")},
    )
    assert migrated.status_code == 200, migrated.text
    account = client.get("/api/v1/account", headers={"Authorization": f"Bearer {user_token}"})
    assert account.status_code == 200, account.text


def test_invalid_backups_do_not_change_live_db(client):
    headers = admin_headers(client)
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": "stay-put", "password": "123456", "expiry_days": 4, "unlimited": True, "max_devices": 1},
    )
    assert created.status_code == 200, created.text
    before = _live_usernames(client)

    plain = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("notes.txt", b"this is not a zip", "text/plain")},
    )
    assert plain.status_code == 400

    missing = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("missing.zip", _zip_bytes({"readme.txt": b"no database"}), "application/zip")},
    )
    assert missing.status_code == 400

    slip = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("slip.zip", _zip_bytes({"../solanvpn.db": b"nope"}), "application/zip")},
    )
    assert slip.status_code == 400

    corrupt_db = tmp_path_db = Path(client.app.state.settings.db_path).parent / "corrupt.db"
    corrupt_db.write_bytes(b"this is not sqlite")
    corrupt = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("corrupt.zip", _zip_bytes({"solanvpn.db": corrupt_db.read_bytes()}), "application/zip")},
    )
    assert corrupt.status_code == 400
    tmp_path_db.unlink(missing_ok=True)

    huge = client.post(
        "/api/v1/admin/backup/restore",
        headers=headers,
        files={"file": ("huge.zip", b"PK" + b"a" * (50 * 1024 * 1024), "application/zip")},
    )
    assert huge.status_code == 413

    assert _live_usernames(client) == before
    assert "stay-put" in before
    stats = client.get("/api/v1/admin/stats", headers=headers)
    assert stats.status_code == 200
