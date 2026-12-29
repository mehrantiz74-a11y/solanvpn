"""Optional Firebase Cloud Messaging HTTP v1 dispatch.

Instant delivery while the app or VPN process is alive uses SSE. FCM is only
attempted when a service-account JSON is configured (FCM_SERVICE_ACCOUNT_FILE or
FCM_SERVICE_ACCOUNT_JSON). FCM_PROJECT_ID is optional: when it is empty the
project_id inside the service-account JSON is used.
Missing configuration is a no-op and never fails announcement publishing.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from typing import Any

import httpx
import jwt

log = logging.getLogger("solanvpn.fcm")
_token_cache: dict[str, Any] = {"value": "", "exp": 0}

# Parallel sends keep the admin "publish" request fast when many devices are registered.
_SEND_CONCURRENCY = 20
# FCM error codes that mean this registration token will never work again.
_DEAD_TOKEN_CODES = {"UNREGISTERED"}


def fcm_configured() -> bool:
    return bool(_project_id() and _service_account())


def _project_id() -> str:
    configured = os.environ.get("FCM_PROJECT_ID", "").strip()
    if configured:
        return configured
    account = _service_account()
    if account is None:
        return ""
    return str(account.get("project_id") or "").strip()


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


def is_dead_token_response(status_code: int, payload: Any) -> bool:
    """True only when FCM says this registration token is gone (app uninstalled / token rotated).

    INVALID_ARGUMENT is deliberately not treated as dead: FCM also returns it for a
    malformed message, and that must never wipe every stored token.
    """
    if status_code not in (400, 404):
        return False
    if not isinstance(payload, dict):
        return False
    error = payload.get("error")
    if not isinstance(error, dict):
        return False
    for detail in error.get("details") or []:
        if isinstance(detail, dict) and str(detail.get("errorCode") or "") in _DEAD_TOKEN_CODES:
            return True
    return status_code == 404 and str(error.get("status") or "") == "NOT_FOUND"


def _unique(tokens: list[str]) -> list[str]:
    seen: set[str] = set()
    result: list[str] = []
    for token in tokens:
        value = (token or "").strip()
        if value and value not in seen:
            seen.add(value)
            result.append(value)
    return result


async def dispatch_announcement(
    tokens: list[str],
    item: dict[str, Any],
    invalid_tokens: list[str] | None = None,
) -> int:
    """Send the announcement to every token. Returns how many sends succeeded.

    Tokens that FCM reports as unregistered are appended to ``invalid_tokens``
    (when given) so the caller can forget them.
    """
    targets = _unique(tokens)
    if not targets or not fcm_configured():
        return 0
    account = _service_account()
    project = _project_id()
    if account is None or not project:
        return 0
    try:
        access = await asyncio.to_thread(_access_token, account)
    except Exception:
        log.exception("FCM auth failed")
        return 0
    url = f"https://fcm.googleapis.com/v1/projects/{project}/messages:send"
    headers = {"Authorization": f"Bearer {access}"}
    semaphore = asyncio.Semaphore(_SEND_CONCURRENCY)

    async with httpx.AsyncClient(timeout=15) as client:

        async def send_one(token: str) -> bool:
            async with semaphore:
                try:
                    response = await client.post(url, headers=headers, json=build_message(token, item))
                except Exception:
                    log.exception("FCM send failed")
                    return False
            if response.status_code < 300:
                return True
            dead = False
            try:
                dead = is_dead_token_response(response.status_code, response.json())
            except Exception:
                dead = response.status_code == 404
            if dead and invalid_tokens is not None:
                invalid_tokens.append(token)
            log.warning("FCM send failed: %s%s", response.status_code, " (token unregistered)" if dead else "")
            return False

        results = await asyncio.gather(*(send_one(token) for token in targets))
    return sum(1 for ok in results if ok)
