"""Password hashing and JWT helpers."""

from __future__ import annotations

from datetime import datetime, timedelta

import hashlib
import hmac

import bcrypt
import jwt


def hash_password(password: str, rounds: int = 12) -> str:
    rounds = min(max(int(rounds), 4), 14)
    # bcrypt accepts at most 72 bytes. Keep the historical truncation so existing hashes still verify.
    secret = password.encode("utf-8")[:72]
    return bcrypt.hashpw(secret, bcrypt.gensalt(rounds=rounds)).decode("utf-8")


def verify_password(password: str, password_hash: str) -> bool:
    try:
        return bcrypt.checkpw(password.encode("utf-8")[:72], password_hash.encode("utf-8"))
    except (ValueError, TypeError):
        return False


def create_token(
    *,
    secret: str,
    subject: str,
    role: str,
    username: str,
    device_id: str | None = None,
    hours: int = 24 * 30,
    token_version: int | None = None,
    password_stamp: str | None = None,
) -> str:
    now = datetime.utcnow()
    payload = {
        "sub": subject,
        "role": role,
        "usr": username,
        "device_id": device_id or "",
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(hours=hours)).timestamp()),
    }
    if token_version is not None:
        payload["tv"] = int(token_version)
    if password_stamp is not None:
        payload["pwd"] = password_stamp
    token = jwt.encode(payload, secret, algorithm="HS256")
    if isinstance(token, bytes):
        return token.decode("utf-8")
    return token


def decode_token(token: str, secret: str) -> dict:
    return jwt.decode(token, secret, algorithms=["HS256"])


def password_session_key(user_id: int) -> str:
    # Stored in the existing settings table; no database schema change.
    return f"user_password_session:{user_id}"


def user_password_stamp(secret: str, user_id: int, password_hash: str) -> str:
    message = f"solan-user-password-session:{user_id}:{password_hash}".encode("utf-8")
    return hmac.new(secret.encode("utf-8"), message, hashlib.sha256).hexdigest()
