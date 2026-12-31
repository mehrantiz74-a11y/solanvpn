"""Mobile REST API consumed by the SolanVPN Android app."""

from __future__ import annotations

import asyncio

import secrets
from datetime import timedelta

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.account import (
    GUEST_USED_MESSAGE,
    account_payload,
    account_status,
    apply_referral,
    apply_traffic_delta,
    binding_id,
    ensure_identity,
    isoformat,
    register_device,
    require_device_model,
    unblock_owned_device,
)
from app.database import begin_immediate, guest_label
from app.deps import current_user, get_session, guest_days, guest_enabled, guest_quota_gb
from app.models import Announcement, Device, Faq, GuestDeviceGrant, Server, User, UserReport, utcnow
from app.ratelimit import client_ip, enforce_rate_limit, release_login_attempt, reserve_login_attempt
from app.sanitize import sanitize_report_text
from app.schemas import GuestIn, HeartbeatIn, LoginIn, ReportIn
from app.security import create_token, hash_password, verify_password, user_password_stamp

router = APIRouter(prefix="/api/v1")


def _token(request: Request, user: User, device_id: str) -> str:
    return create_token(
        secret=request.app.state.settings.secret_key,
        subject=str(user.id),
        role="user",
        username=user.username,
        device_id=device_id,
        hours=24 * 30,
        password_stamp=user_password_stamp(request.app.state.settings.secret_key, user.id, user.password_hash),
    )


@router.get("/health")
async def health(request: Request) -> dict:
    settings = request.app.state.settings
    return {"ok": True, "brand": settings.brand_name, "version": settings.api_version}


@router.post("/reports")
async def submit_report(body: ReportIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    enforce_rate_limit(request, "crash-report", 20)
    kind = body.report_type.strip().lower()
    if kind not in {"crash", "error", "manual"}:
        raise HTTPException(status_code=400, detail="نوع گزارش نامعتبر است")
    summary = sanitize_report_text(body.summary, 500)
    logs = sanitize_report_text(body.logs, 20000)
    if not summary and not logs:
        raise HTTPException(status_code=400, detail="گزارش خالی است")
    username = sanitize_report_text(body.username, 64)
    row = UserReport(
        report_type=kind,
        summary=summary or logs[:180],
        logs=logs,
        device_model=sanitize_report_text(body.device_model, 128),
        android_version=sanitize_report_text(body.android_version, 32),
        app_version=sanitize_report_text(body.app_version, 32),
        username=await _report_username(session, username),
        created_at=utcnow(),
    )
    session.add(row)
    await session.flush()
    return {"ok": True, "id": row.id}


@router.post("/auth/login")
async def login(body: LoginIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    username = body.username.strip()
    ip = client_ip(request)
    pair_key = f"mobile-login:{ip}:{username.lower()}"
    ip_key = f"mobile-login-ip:{ip}"
    reserve_login_attempt(request, [(pair_key, 10), (ip_key, 30)])
    user = await session.scalar(select(User).where(User.username == username))
    if user is None or user.is_guest or not await asyncio.to_thread(verify_password, body.password, user.password_hash):
        raise HTTPException(status_code=401, detail="نام کاربری یا رمز عبور نادرست است")
    release_login_attempt(request, [pair_key, ip_key])
    await begin_immediate(session)
    await session.refresh(user)
    await ensure_identity(session, user)
    await apply_referral(session, user, body.referral_code)
    device = await register_device(
        session,
        user,
        binding_id(body.device_fingerprint, body.device_id),
        require_device_model(body.device_model),
        body.os_version,
        body.app_version,
    )
    return {
        "access_token": _token(request, user, device.device_id),
        "token_type": "bearer",
        "account": account_payload(user),
    }


async def _next_guest_number(session: AsyncSession) -> int:
    """Next free guest number. Call only while holding the BEGIN IMMEDIATE writer lock."""
    highest_numbered = await session.scalar(select(func.max(User.guest_number)))
    # Guests created before numbering existed but not yet numbered (should not happen
    # after startup migration) still occupy a slot in creation order.
    unnumbered = await session.scalar(
        select(func.count()).select_from(User).where(
            User.guest_number.is_(None),
            (User.is_guest.is_(True)) | (User.username.like("guest-%")),
        )
    )
    candidate = int(highest_numbered or 0) + int(unnumbered or 0) + 1
    while True:
        taken_name = await session.scalar(select(User.id).where(User.username == guest_label(candidate)))
        taken_number = await session.scalar(select(User.id).where(User.guest_number == candidate))
        if taken_name is None and taken_number is None:
            return candidate
        candidate += 1


async def _report_username(session: AsyncSession, username: str) -> str:
    """Reports carry the username the phone knows. Older guest phones still send
    guest-<fingerprint>; store «مهمان N» instead so the panel shows the guest number.
    The stored report is display-only and is never sent back to the app."""
    if not username.startswith("guest-"):
        return username
    user = await session.scalar(select(User).where(User.username == username))
    if user is not None and user.guest_number:
        return guest_label(user.guest_number)
    return username


@router.post("/auth/guest")
async def guest(body: GuestIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    enforce_rate_limit(request, "mobile-guest", 10)
    if not await guest_enabled(session):
        raise HTTPException(status_code=403, detail="ورود مهمان غیرفعال است")
    fingerprint = binding_id(body.device_fingerprint, body.device_id)
    model = require_device_model(body.device_model)
    # bcrypt takes ~270 ms. Compute the throwaway guest password BEFORE taking the
    # SQLite writer lock so heartbeats and logins are not blocked while it runs.
    # It is only used when this device has no guest yet; that is checked under the lock.
    new_guest_password_hash = await asyncio.to_thread(hash_password, 
        secrets.token_urlsafe(24), request.app.state.settings.bcrypt_rounds
    )
    await begin_immediate(session)
    grant = await session.scalar(select(GuestDeviceGrant).where(GuestDeviceGrant.device_fingerprint == fingerprint))
    if grant is None:
        quota_gb = await guest_quota_gb(session)
        days = await guest_days(session)
        # Sequential guest name «مهمان ۱», «مهمان ۲», ... The writer lock taken by
        # begin_immediate() above serializes concurrent guest registrations, and the
        # unique indexes on users.username / users.guest_number are the last guard.
        guest_number = await _next_guest_number(session)
        user = User(
            username=guest_label(guest_number),
            guest_number=guest_number,
            password_hash=new_guest_password_hash,
            expires_at=utcnow() + timedelta(days=days),
            traffic_limit_bytes=int(quota_gb * (1024 ** 3)),
            used_bytes=0,
            max_devices=1,
            is_active=True,
            is_guest=True,
            masked_ip="10.**.**.8",
            note="کاربر مهمان",
            created_at=utcnow(),
        )
        session.add(user)
        await session.flush()
        session.add(GuestDeviceGrant(device_fingerprint=fingerprint, user_id=user.id, created_at=utcnow()))
        await session.flush()
    else:
        user = await session.get(User, grant.user_id)
        if user is None or not user.is_guest or account_status(user) != "active":
            raise HTTPException(status_code=403, detail=GUEST_USED_MESSAGE)
    await ensure_identity(session, user)
    await apply_referral(session, user, body.referral_code)
    device = await register_device(session, user, fingerprint, model, body.os_version, body.app_version)
    return {
        "access_token": _token(request, user, device.device_id),
        "token_type": "bearer",
        "account": account_payload(user),
    }


@router.get("/account")
async def account(user: User = Depends(current_user)) -> dict:
    return account_payload(user)


@router.get("/servers")
async def servers(session: AsyncSession = Depends(get_session), user: User = Depends(current_user)) -> dict:
    status = account_status(user)
    if status != "active":
        detail = {
            "limited": "حجم اشتراک تمام شده است",
            "expired": "اشتراک منقضی شده است",
            "disabled": "حساب غیرفعال شده است",
        }.get(status, "این حساب اجازه دریافت سرور ندارد")
        raise HTTPException(status_code=403, detail=detail)
    rows = (
        await session.scalars(select(Server).where(Server.is_active.is_(True)).order_by(Server.sort_order, Server.id))
    ).all()
    return {
        "servers": [
            {
                "id": row.id,
                "name": row.name,
                "country_code": row.country_code,
                "country_name": row.country_name,
                "operator_tag": row.operator_tag,
                "is_dedicated": row.is_dedicated,
                "is_ai": row.is_ai,
                "is_recommended": row.is_recommended,
                "config_uri": row.config_uri,
                "host": row.host,
                "port": row.port,
                "masked_ip": row.masked_ip,
                "protocol": row.protocol,
            }
            for row in rows
        ]
    }


@router.get("/devices")
@router.get("/account/devices")
async def devices(user: User = Depends(current_user), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (
        await session.scalars(
            select(Device).where(Device.user_id == user.id).order_by(Device.is_revoked, Device.last_seen.desc())
        )
    ).all()
    active_rows = [row for row in rows if not row.is_revoked]
    primary_id = min(active_rows, key=lambda row: (row.created_at or utcnow(), row.id)).id if active_rows else None
    return {"devices": [_device_out(row, primary_id) for row in rows]}


async def _owned_device(session: AsyncSession, user: User, device_id: int) -> Device:
    row = await session.get(Device, device_id)
    if row is None or row.user_id != user.id:
        raise HTTPException(status_code=404, detail="دستگاه پیدا نشد")
    return row


@router.post("/account/devices/{device_id}/revoke")
@router.post("/subscription/devices/{device_id}/revoke")
async def revoke_own_device(
    device_id: int,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await _owned_device(session, user, device_id)
    row.is_revoked = True
    return {"ok": True, "device": _device_out(row)}


@router.post("/account/devices/{device_id}/unblock")
@router.post("/subscription/devices/{device_id}/unblock")
async def unblock_own_device(
    device_id: int,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    await begin_immediate(session)
    row = await _owned_device(session, user, device_id)
    await unblock_owned_device(session, user, row)
    return {"ok": True, "device": _device_out(row)}


@router.post("/devices/heartbeat")
async def heartbeat(
    body: HeartbeatIn,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    device_id = (request.state.device_id or body.device_id).strip()
    if body.device_id.strip() != device_id:
        raise HTTPException(status_code=403, detail="دستگاه با نشست هم‌خوان نیست")
    await begin_immediate(session)
    device = await session.scalar(select(Device).where(Device.user_id == user.id, Device.device_id == device_id))
    if device is None or device.is_revoked:
        raise HTTPException(status_code=401, detail="این دستگاه مسدود شده است")
    user = await session.get(User, user.id)
    if user is None:
        raise HTTPException(status_code=401, detail="کاربر پیدا نشد")
    if body.device_model:
        device.device_model = body.device_model[:128]
    if body.os_version:
        device.os_version = body.os_version[:32]
    if body.app_version:
        device.app_version = body.app_version[:32]
    server_epoch = int(user.traffic_reset_epoch or 0)
    stale_epoch = body.traffic_reset_epoch is not None and int(body.traffic_reset_epoch) < server_epoch
    # A report minted before the latest traffic reset must not recharge old lifetime bytes,
    # even if it arrives after the client has already restarted its counters.
    added = 0 if stale_epoch else apply_traffic_delta(device, user, body.upload_bytes, body.download_bytes)
    # Presence: every heartbeat marks the device as seen; traffic growth means the
    # VPN tunnel is actually carrying data (the UI also heartbeats while disconnected).
    beat_at = utcnow()
    device.last_heartbeat_at = beat_at
    if added > 0:
        device.last_traffic_at = beat_at
    if added:
        await session.execute(
            update(User)
            .where(User.id == user.id)
            .values(used_bytes=func.coalesce(User.used_bytes, 0) + added)
        )
    await session.flush()
    await session.refresh(user)
    payload = account_payload(user)
    exhausted = payload["status"] == "limited"
    blocked = payload["status"] != "active"
    return {
        "ok": True,
        "account_status": payload["status"],
        "account": payload,
        "quota_exhausted": exhausted,
        "disconnect": blocked,
        "traffic_reset_epoch": payload["traffic_reset_epoch"],
    }


@router.get("/news")
async def news(
    since_id: int = Query(default=0, ge=0),
    session: AsyncSession = Depends(get_session),
    _: User = Depends(current_user),
) -> dict:
    rows = (
        await session.scalars(
            select(Announcement).where(Announcement.is_active.is_(True)).order_by(Announcement.id.desc())
        )
    ).all()
    items = [
        {
            "id": row.id,
            "title": row.title,
            "body": row.body,
            "is_special": row.is_special,
            "jalali_date": row.jalali_date,
            "created_at": isoformat(row.created_at),
        }
        for row in rows
    ]
    unread = sum(1 for item in items if item["id"] > since_id)
    return {"unread_count": unread, "items": items}


@router.get("/faq")
async def faq(session: AsyncSession = Depends(get_session), _: User = Depends(current_user)) -> dict:
    rows = (
        await session.scalars(
            select(Faq).where(Faq.is_active.is_(True)).order_by(Faq.sort_order, Faq.id)
        )
    ).all()
    return {
        "items": [
            {"id": row.id, "question": row.question, "answer": row.answer, "sort_order": row.sort_order}
            for row in rows
        ]
    }


def _device_out(row: Device, primary_id: int | None = None) -> dict:
    used = (row.upload_bytes or 0) + (row.download_bytes or 0)
    return {
        "id": row.id,
        "device_id": row.device_id,
        "device_model": row.device_model,
        "os_version": row.os_version or "",
        "app_version": row.app_version or "",
        "used_mb": round(used / (1024 * 1024), 1),
        "used_bytes": used,
        "is_active": not row.is_revoked,
        "is_primary": primary_id is not None and row.id == primary_id,
        "last_seen": isoformat(row.last_seen),
    }
