"""Optional Firebase Cloud Messaging HTTP v1 dispatch.

Instant delivery while the app or VPN process is alive uses SSE. FCM is only
attempted when FCM_PROJECT_ID and a service-account JSON are configured.
Missing configuration is a no-op and never fails announcement publishing.
"""

from __future__ import annotations

import json
import logging
import os
import time
from typing import Any

import httpx
import jwt

log = logging.getLogger("solanvpn.fcm")
_token_cache: dict[str, Any] = {"value": "", "exp": 0}


def fcm_configured() -> bool:
    return bool(_project_id() and _service_account())


def _project_id() -> str:
    return os.environ.get("FCM_PROJECT_ID", "").strip()


def _service_account() -> dict[str, Any] | None:
    raw = os.environ.get("FCM_SERVICE_ACCOUNT_JSON", "").strip()
    path = os.environ.get("FCM_SERVICE_ACCOUNT_FILE", "").strip()
    try:
        if raw:
            return json.loads(raw)
        if path and os.path.isfile(path):
            with open(path, encoding="utf-8") as handle:
                return json.load(handle)
    except (OSError, json.JSONDecodeError):
        log.warning("FCM service account could not be read")
    return None


def _access_token(account: dict[str, Any]) -> str:
    now = int(time.time())
    if _token_cache["value"] and _token_cache["exp"] > now + 60:
        return str(_token_cache["value"])
    assertion = jwt.encode(
        {
            "iss": account["client_email"],
            "scope": "https://www.googleapis.com/auth/firebase.messaging",
            "aud": "https://oauth2.googleapis.com/token",
            "iat": now,
            "exp": now + 3600,
        },
        account["private_key"],
        algorithm="RS256",
    )
    response = httpx.post(
        "https://oauth2.googleapis.com/token",
        data={"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": assertion},
        timeout=15,
    )
    response.raise_for_status()
    payload = response.json()
    _token_cache["value"] = payload["access_token"]
    _token_cache["exp"] = now + int(payload.get("expires_in", 3600))
    return str(_token_cache["value"])


def build_message(token: str, item: dict[str, Any]) -> dict[str, Any]:
    special = bool(item.get("is_special"))
    title = str(item.get("title") or "اعلان صولان")
    body = str(item.get("body") or "")
    item_id = str(item.get("id") or "")
    return {
        "message": {
            "token": token,
            "data": {
                "id": item_id,
                "title": title,
                "body": body,
                "is_special": "1" if special else "0",
                "jalali_date": str(item.get("jalali_date") or ""),
            },
            "android": {
                "priority": "HIGH",
                "notification": {
                    "channel_id": "solan_announcements",
                    "tag": f"solan-announcement-{item_id}",
                    "title": f"اعلان ویژه: {title}" if special else title,
                    "body": body,
                    "notification_priority": "PRIORITY_HIGH",
                    "visibility": "PUBLIC",
                    "default_sound": True,
                    "default_vibrate_timings": True,
                },
            },
        }
    }


async def dispatch_announcement(tokens: list[str], item: dict[str, Any]) -> int:
    if not tokens or not fcm_configured():
        return 0
    account = _service_account()
    project = _project_id()
    if account is None or not project:
        return 0
    sent = 0
    try:
        access = _access_token(account)
    except Exception:
        log.exception("FCM auth failed")
        return 0
    url = f"https://fcm.googleapis.com/v1/projects/{project}/messages:send"
    headers = {"Authorization": f"Bearer {access}"}
    async with httpx.AsyncClient(timeout=15) as client:
        for token in tokens:
            try:
                response = await client.post(url, headers=headers, json=build_message(token, item))
                if response.status_code < 300:
                    sent += 1
                else:
                    log.warning("FCM send failed: %s", response.status_code)
            except Exception:
                log.exception("FCM send failed")
    return sent
