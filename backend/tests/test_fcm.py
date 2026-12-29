import asyncio

from app import fcm
from app.fcm import build_message, fcm_configured, is_dead_token_response


def test_fcm_stays_disabled_without_credentials(monkeypatch):
    monkeypatch.delenv("FCM_PROJECT_ID", raising=False)
    monkeypatch.delenv("FCM_SERVICE_ACCOUNT_JSON", raising=False)
    monkeypatch.delenv("FCM_SERVICE_ACCOUNT_FILE", raising=False)
    assert fcm_configured() is False


def test_fcm_message_is_high_priority_and_public():
    payload = build_message("device-token", {"id": 9, "title": "تعمیرات", "body": "امشب", "is_special": True})
    android = payload["message"]["android"]
    assert android["priority"] == "HIGH"
    assert android["notification"]["visibility"] == "PUBLIC"
    assert android["notification"]["channel_id"] == "solan_announcements"
    assert payload["message"]["data"]["id"] == "9"


def test_fcm_project_id_falls_back_to_service_account_file(monkeypatch, tmp_path):
    account = tmp_path / "sa.json"
    account.write_text('{"project_id": "solanvpn", "client_email": "x", "private_key": "y"}', encoding="utf-8")
    monkeypatch.delenv("FCM_PROJECT_ID", raising=False)
    monkeypatch.delenv("FCM_SERVICE_ACCOUNT_JSON", raising=False)
    monkeypatch.setenv("FCM_SERVICE_ACCOUNT_FILE", str(account))
    assert fcm_configured() is True
    monkeypatch.setenv("FCM_PROJECT_ID", "other-project")
    assert fcm._project_id() == "other-project"


def _unregistered():
    return {
        "error": {
            "code": 404,
            "message": "Requested entity was not found.",
            "status": "NOT_FOUND",
            "details": [{"@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", "errorCode": "UNREGISTERED"}],
        }
    }


def test_dead_token_detection_is_narrow():
    assert is_dead_token_response(404, _unregistered()) is True
    bad_message = {
        "error": {
            "code": 400,
            "status": "INVALID_ARGUMENT",
            "details": [{"errorCode": "INVALID_ARGUMENT"}],
        }
    }
    assert is_dead_token_response(400, bad_message) is False
    assert is_dead_token_response(401, {"error": {"status": "UNAUTHENTICATED"}}) is False
    assert is_dead_token_response(500, None) is False


class _FakeResponse:
    def __init__(self, status_code, payload=None):
        self.status_code = status_code
        self._payload = payload or {}

    def json(self):
        return self._payload


class _FakeClient:
    sent: list[str] = []

    def __init__(self, *args, **kwargs):
        pass

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return False

    async def post(self, url, headers=None, json=None):
        token = json["message"]["token"]
        _FakeClient.sent.append(token)
        assert "/projects/solanvpn/" in url
        if token == "dead-token":
            return _FakeResponse(404, _unregistered())
        return _FakeResponse(200, {"name": "ok"})


def test_dispatch_dedupes_tokens_and_reports_unregistered(monkeypatch, tmp_path):
    account = tmp_path / "sa.json"
    account.write_text('{"project_id": "solanvpn", "client_email": "x", "private_key": "y"}', encoding="utf-8")
    monkeypatch.delenv("FCM_PROJECT_ID", raising=False)
    monkeypatch.delenv("FCM_SERVICE_ACCOUNT_JSON", raising=False)
    monkeypatch.setenv("FCM_SERVICE_ACCOUNT_FILE", str(account))
    monkeypatch.setattr(fcm, "_access_token", lambda account: "access")
    monkeypatch.setattr(fcm.httpx, "AsyncClient", _FakeClient)
    _FakeClient.sent = []
    invalid: list[str] = []
    sent = asyncio.run(
        fcm.dispatch_announcement(
            ["live-a", "dead-token", "live-a", "", "live-b"],
            {"id": 3, "title": "t", "body": "b"},
            invalid,
        )
    )
    assert sent == 2
    assert sorted(_FakeClient.sent) == ["dead-token", "live-a", "live-b"]
    assert invalid == ["dead-token"]


def _admin(client):
    response = client.post("/api/v1/admin/login", json={"username": "admin", "password": "admin-pass"})
    assert response.status_code == 200, response.text
    return {"Authorization": "Bearer " + response.json()["access_token"]}


def _login(client, headers, username, device_id):
    created = client.post(
        "/api/v1/admin/users",
        headers=headers,
        json={"username": username, "password": "123456", "expiry_days": 10, "unlimited": True, "max_devices": 3},
    )
    assert created.status_code == 200, created.text
    login = client.post(
        "/api/v1/auth/login",
        json={"username": username, "password": "123456", "device_id": device_id, "device_model": "A53"},
    )
    assert login.status_code == 200, login.text
    return {"Authorization": "Bearer " + login.json()["access_token"]}


def _stored_tokens(client):
    import sqlite3

    path = client.app.state.settings.db_path
    with sqlite3.connect(path) as db:
        return sorted(row[0] for row in db.execute("select push_token from devices where push_token != ''"))


def test_push_token_moves_to_latest_device_row(client):
    headers = _admin(client)
    first = _login(client, headers, "pushmove", "phone-a")
    assert client.post("/api/v1/devices/push-token", headers=first, json={"token": "shared-fcm-token"}).status_code == 200
    second = client.post(
        "/api/v1/auth/login",
        json={"username": "pushmove", "password": "123456", "device_id": "phone-b", "device_model": "A53"},
    )
    assert second.status_code == 200, second.text
    other = {"Authorization": "Bearer " + second.json()["access_token"]}
    assert client.post("/api/v1/devices/push-token", headers=other, json={"token": "shared-fcm-token"}).status_code == 200
    assert _stored_tokens(client) == ["shared-fcm-token"]


def test_admin_announcement_forgets_unregistered_tokens(client, monkeypatch):
    headers = _admin(client)
    auth = _login(client, headers, "pushdead", "phone-dead")
    assert client.post("/api/v1/devices/push-token", headers=auth, json={"token": "dead-token"}).status_code == 200
    alive = _login(client, headers, "pushalive", "phone-alive")
    assert client.post("/api/v1/devices/push-token", headers=alive, json={"token": "live-token"}).status_code == 200

    async def fake_dispatch(tokens, item, invalid_tokens=None):
        assert sorted(tokens) == ["dead-token", "live-token"]
        if invalid_tokens is not None:
            invalid_tokens.append("dead-token")
        return 1

    monkeypatch.setattr("app.routers.admin.dispatch_announcement", fake_dispatch)
    created = client.post(
        "/api/v1/admin/announcements",
        headers=headers,
        json={"title": "خبر", "body": "متن", "is_special": False, "jalali_date": "", "is_active": True},
    )
    assert created.status_code == 200, created.text
    assert _stored_tokens(client) == ["live-token"]
