"""Account status, traffic labels and device registration."""

from __future__ import annotations

from datetime import datetime, timedelta

from fastapi import HTTPException
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import guest_label
from app.codes import new_referral_code, new_subscription_key
from app.models import Device, User, utcnow
from app.parsers import normalize_masked_ip


def isoformat(value: datetime | None) -> str | None:
    if value is None:
        return None
    return value.isoformat(timespec="seconds") + "Z"


def account_status(user: User, now: datetime | None = None) -> str:
    now = now or utcnow()
    if not user.is_active:
        return "disabled"
    if user.expires_at is not None and user.expires_at <= now:
        return "expired"
    if user.traffic_limit_bytes is not None and user.used_bytes >= user.traffic_limit_bytes:
        return "limited"
    return "active"


def remaining_days(user: User, now: datetime | None = None) -> int:
    now = now or utcnow()
    if user.expires_at is None:
        return 0
    return max(0, (user.expires_at.date() - now.date()).days)


def gb(value: int | None) -> float | None:
    if value is None:
        return None
    return round(value / (1024 ** 3), 3)


def traffic_label(user: User) -> str:
    if user.traffic_limit_bytes is None:
        return "نامحدود"
    remaining = max(0, user.traffic_limit_bytes - user.used_bytes)
    if remaining >= 1024 ** 3:
        amount = remaining / (1024 ** 3)
        return f"{amount:.1f} گیگ"
    amount = remaining / (1024 ** 2)
    return f"{amount:.0f} مگ"


def remaining_seconds(user: User, now: datetime | None = None) -> int:
    now = now or utcnow()
    if user.expires_at is None:
        return 0
    return max(0, int((user.expires_at - now).total_seconds()))


def account_payload(user: User) -> dict:
    status = account_status(user)
    return {
        "username": user.username,
        "status": status,
        "is_active": status == "active",
        "expires_at": isoformat(user.expires_at),
        "remaining_days": remaining_days(user),
        "remaining_seconds": remaining_seconds(user),
        "traffic_limit_gb": gb(user.traffic_limit_bytes),
        "traffic_used_gb": gb(user.used_bytes) or 0,
        "is_unlimited": user.traffic_limit_bytes is None,
        "remaining_label": traffic_label(user),
        "masked_ip": user.masked_ip,
        "max_devices": user.max_devices,
        "is_guest": user.is_guest,
        "subscription_key": user.subscription_key or "",
        "referral_code": user.referral_code or "",
        "referred": bool(user.referred_by_id),
        "used_bytes": int(user.used_bytes or 0),
        "traffic_limit_bytes": user.traffic_limit_bytes,
        "traffic_reset_epoch": int(user.traffic_reset_epoch or 0),
        "created_at": isoformat(user.created_at),
    }


def is_guest_user(user: User) -> bool:
    return bool(user.is_guest) or (user.username or "").startswith("guest-")


def guest_display_name(user: User | None) -> str:
    """Panel name of a user: «مهمان N» for guests that have a number, else the username."""
    if user is None:
        return ""
    if user.guest_number and is_guest_user(user):
        return guest_label(user.guest_number)
    return user.username or ""


def admin_user_payload(user: User) -> dict:
    payload = account_payload(user)
    payload.update(
        {
            "id": user.id,
            "guest_number": user.guest_number,
            "display_name": guest_display_name(user) if is_guest_user(user) else (user.username or ""),
            "note": user.note or "",
            "used_bytes": user.used_bytes,
            "traffic_limit_bytes": user.traffic_limit_bytes,
            "created_at": isoformat(user.created_at),
        }
    )
    return payload


def bytes_from_gb(value: float | None) -> int | None:
    if value is None:
        return None
    return int(float(value) * (1024 ** 3))


def expiry_from(days: int | None = None, when: datetime | None = None) -> datetime:
    if when is not None:
        return when.replace(tzinfo=None) if when.tzinfo else when
    return utcnow() + timedelta(days=days if days is not None else 30)


async def active_device_count(session: AsyncSession, user_id: int) -> int:
    count = await session.scalar(
        select(func.count()).select_from(Device).where(Device.user_id == user_id, Device.is_revoked.is_(False))
    )
    return int(count or 0)


async def unblock_owned_device(session: AsyncSession, user: User, device: Device) -> None:
    if not device.is_revoked:
        return
    if await active_device_count(session, user.id) >= max(1, user.max_devices):
        raise HTTPException(status_code=403, detail="سقف مجاز دستگاه‌های این اشتراک تکمیل شده است.")
    device.is_revoked = False
    # Do not touch last_seen here: an admin (or the user) unblocking a device is not a
    # visit by that device, and last_seen feeds the panel's last-visit display.


async def register_device(
    session: AsyncSession,
    user: User,
    device_id: str,
    device_model: str,
    os_version: str = "",
    app_version: str = "",
) -> Device:
    device_id = (device_id or "").strip()[:128]
    device_model = ((device_model or "Android").strip() or "Android")[:128]
    os_version = (os_version or "").strip()[:32]
    app_version = (app_version or "").strip()[:32]
    if not device_id:
        raise HTTPException(status_code=400, detail="شناسه دستگاه لازم است")
    result = await session.execute(
        select(Device).where(Device.user_id == user.id, Device.device_id == device_id)
    )
    device = result.scalar_one_or_none()
    if device is not None and device.is_revoked:
        raise HTTPException(status_code=403, detail="این دستگاه مسدود شده است")
    if device is None:
        count = await session.scalar(
            select(func.count())
            .select_from(Device)
            .where(Device.user_id == user.id, Device.is_revoked.is_(False))
        )
        limit = max(1, user.max_devices)
        if (count or 0) >= limit:
            if limit == 1:
                detail = "این اشتراک تک‌کاربره است و قبلاً روی گوشی دیگری فعال شده است. ابتدا از گوشی قبلی خارج شوید یا به پشتیبانی پیام دهید."
            else:
                detail = f"سقف مجاز دستگاه‌های این اشتراک ({limit} دستگاه) تکمیل شده است."
            raise HTTPException(status_code=403, detail=detail)
        device = Device(
            user_id=user.id,
            device_id=device_id,
            device_model=device_model,
            upload_bytes=0,
            download_bytes=0,
            last_upload_report=0,
            last_download_report=0,
            is_revoked=False,
            os_version=os_version,
            app_version=app_version,
            last_seen=utcnow(),
            created_at=utcnow(),
        )
        session.add(device)
        await session.flush()
    else:
        device.device_model = device_model
        if os_version:
            device.os_version = os_version
        if app_version:
            device.app_version = app_version
        device.last_seen = utcnow()
    if not user.masked_ip:
        user.masked_ip = normalize_masked_ip("", user.username)
    return device


def binding_id(device_fingerprint: str | None, device_id: str | None) -> str:
    value = (device_fingerprint or "").strip() or (device_id or "").strip()
    if not value:
        raise HTTPException(status_code=400, detail="شناسه دستگاه لازم است")
    return value[:128]


def require_device_model(device_model: str | None) -> str:
    model = (device_model or "").strip()
    if not model:
        raise HTTPException(status_code=400, detail="مدل دستگاه لازم است")
    return model[:128]


GUEST_USED_MESSAGE = "اشتراک مهمان (رایگان) این گوشی قبلاً استفاده شده است. برای ادامه، اشتراک تهیه کنید."


def apply_traffic_delta(device: Device, user: User, upload_bytes: int, download_bytes: int) -> int:
    upload_bytes = max(0, int(upload_bytes))
    download_bytes = max(0, int(download_bytes))

    def _delta(reported: int, last: int) -> int:
        if reported < last:
            return reported
        return reported - last

    up = _delta(upload_bytes, device.last_upload_report or 0)
    down = _delta(download_bytes, device.last_download_report or 0)
    device.last_upload_report = upload_bytes
    device.last_download_report = download_bytes
    device.upload_bytes = (device.upload_bytes or 0) + up
    device.download_bytes = (device.download_bytes or 0) + down
    # The caller adds this delta with an atomic UPDATE so two heartbeats
    # cannot lose or double-count used_bytes.
    device.last_seen = utcnow()
    return up + down


async def ensure_identity(session: AsyncSession, user: User) -> None:
    if not user.subscription_key:
        user.subscription_key = await _unique_code(session, User.subscription_key, new_subscription_key)
    if not user.referral_code:
        user.referral_code = await _unique_code(session, User.referral_code, new_referral_code)
    if not user.masked_ip:
        user.masked_ip = normalize_masked_ip("", user.username)


async def _unique_code(session: AsyncSession, column, factory) -> str:
    for _ in range(12):
        value = factory()
        found = await session.scalar(select(User).where(column == value))
        if found is None:
            return value
    raise HTTPException(status_code=500, detail="ساخت کد یکتا ناموفق بود")


async def apply_referral(session: AsyncSession, user: User, code: str | None) -> None:
    text = (code or "").strip().upper()
    if not text or user.referred_by_id:
        return
    owner = await session.scalar(select(User).where(User.referral_code == text))
    if owner is None or owner.id == user.id:
        raise HTTPException(status_code=400, detail="کد معرف معتبر نیست")
    user.referred_by_id = owner.id
