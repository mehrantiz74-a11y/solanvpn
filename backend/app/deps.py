"""Auth dependencies."""

from __future__ import annotations

from fastapi import Depends, HTTPException, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import session_dependency
from app.models import AdminUser, Device, Setting, User
import hmac

from app.security import decode_token, password_session_key, user_password_stamp

bearer = HTTPBearer(auto_error=False)


async def get_session(request: Request) -> AsyncSession:
    async for session in session_dependency(request):
        yield session


async def guest_enabled(session: AsyncSession) -> bool:
    row = await session.get(Setting, "guest_enabled")
    if row is None:
        row = await session.get(Setting, "guest_login_enabled")
    if row is None:
        return True
    return row.value == "1"


async def guest_quota_gb(session: AsyncSession) -> float:
    row = await session.get(Setting, "guest_quota_gb")
    try:
        value = float(row.value) if row is not None and row.value.strip() else 2.0
    except ValueError:
        value = 2.0
    return max(0.0, value)


async def guest_days(session: AsyncSession) -> int:
    row = await session.get(Setting, "guest_days")
    try:
        value = int(float(row.value)) if row is not None and row.value.strip() else 2
    except ValueError:
        value = 2
    return max(0, value)


async def _payload(request: Request, credentials: HTTPAuthorizationCredentials | None) -> dict:
    if credentials is None or not credentials.credentials:
        raise HTTPException(status_code=401, detail="ورود لازم است")
    try:
        return decode_token(credentials.credentials, request.app.state.settings.secret_key)
    except Exception as exc:
        raise HTTPException(status_code=401, detail="نشست نامعتبر است") from exc


async def _admin_from_payload(payload: dict, session: AsyncSession) -> AdminUser:
    if payload.get("role") != "admin":
        raise HTTPException(status_code=403, detail="دسترسی مدیر لازم است")
    admin = await session.get(AdminUser, int(payload["sub"]))
    if admin is None:
        raise HTTPException(status_code=401, detail="مدیر پیدا نشد")
    expected = int(admin.token_version or 0)
    presented = payload.get("tv", 0)
    try:
        presented_version = int(presented)
    except (TypeError, ValueError):
        presented_version = -1
    if presented_version != expected:
        raise HTTPException(status_code=401, detail="نشست مدیر باطل شده است")
    return admin


async def current_admin(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    session: AsyncSession = Depends(get_session),
) -> AdminUser:
    payload = await _payload(request, credentials)
    return await _admin_from_payload(payload, session)


async def require_admin(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
) -> None:
    """Authenticate an admin and close the DB session before a restore replaces the engine."""
    payload = await _payload(request, credentials)
    factory = request.app.state.sessions
    async with factory() as session:
        await _admin_from_payload(payload, session)
        await session.commit()


async def current_user(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    session: AsyncSession = Depends(get_session),
) -> User:
    payload = await _payload(request, credentials)
    if payload.get("role") != "user":
        raise HTTPException(status_code=401, detail="نشست کاربر نامعتبر است")
    user = await session.get(User, int(payload["sub"]))
    if user is None:
        raise HTTPException(status_code=401, detail="کاربر پیدا نشد")
    if user.is_guest and not await guest_enabled(session):
        raise HTTPException(status_code=403, detail="ورود مهمان غیرفعال است")
    changed = await session.get(Setting, password_session_key(user.id))
    if changed is not None:
        presented = payload.get("pwd")
        expected = user_password_stamp(request.app.state.settings.secret_key, user.id, user.password_hash)
        if not isinstance(presented, str) or not hmac.compare_digest(presented.encode("utf-8"), expected.encode("utf-8")):
            raise HTTPException(status_code=401, detail="رمز عبور تغییر کرده است؛ دوباره وارد شوید")
    device_id = (payload.get("device_id") or "").strip()
    if device_id:
        device = await session.scalar(
            select(Device).where(Device.user_id == user.id, Device.device_id == device_id)
        )
        if device is None or device.is_revoked:
            raise HTTPException(status_code=401, detail="این دستگاه از حساب خارج شده است")
    request.state.device_id = device_id
    return user
