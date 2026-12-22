from app.fcm import build_message, fcm_configured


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
