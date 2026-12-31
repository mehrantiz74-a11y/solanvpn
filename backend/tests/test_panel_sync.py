from __future__ import annotations

import base64

from app.routers.admin import normalize_subscription_url
from tests.conftest import admin_headers

VLESS = "vless://11111111-1111-1111-1111-111111111111@sync.example.com:443?security=tls&type=tcp#sync"
BLOB = base64.b64encode((VLESS + "\n").encode()).decode()


def test_normalize_subscription_url():
    assert normalize_subscription_url("  https://a.example/sub  ") == "https://a.example/sub"
    assert normalize_subscription_url("a.example:2096/sub/x") == "https://a.example:2096/sub/x"
    assert normalize_subscription_url("") == ""
    assert normalize_subscription_url("vless://abc") == "vless://abc"


def _fake(monkeypatch, seen):
    async def fake_fetch(url: str) -> str:
        seen.append(url)
        return BLOB
    monkeypatch.setattr("app.routers.admin.fetch_text", fake_fetch)


def test_empty_url_resyncs_saved_subscriptions(client, monkeypatch):
    headers = admin_headers(client)
    empty = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": ""})
    assert empty.status_code == 400
    assert "وارد کنید" in empty.json()["detail"]
    seen = []
    _fake(monkeypatch, seen)
    first = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": "https://1.1.1.1/sub"})
    assert first.status_code == 200, first.text
    again = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": ""})
    assert again.status_code == 200, again.text
    assert again.json()["resynced"] is True
    assert again.json()["updated"] == 1
    assert len(client.get("/api/v1/admin/subscriptions", headers=headers).json()["subscriptions"]) == 1


def test_same_url_does_not_create_duplicate_subscription(client, monkeypatch):
    headers = admin_headers(client)
    seen = []
    _fake(monkeypatch, seen)
    a = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": "https://1.1.1.1/sub"})
    b = client.post("/api/v1/admin/servers/import-url", headers=headers, json={"url": " 1.1.1.1/sub "})
    assert a.status_code == 200 and b.status_code == 200, b.text
    assert a.json()["subscription_id"] == b.json()["subscription_id"]
    assert seen[-1] == "https://1.1.1.1/sub"
    assert len(client.get("/api/v1/admin/subscriptions", headers=headers).json()["subscriptions"]) == 1
