"""Admin JSON API used by the Persian web panel."""

from __future__ import annotations

import hashlib
import tempfile
from datetime import timedelta
from pathlib import Path

import shutil

from fastapi import APIRouter, Depends, File, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse
from starlette.background import BackgroundTask
from sqlalchemy import delete, func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.account import admin_user_payload, apply_traffic_delta, bytes_from_gb, ensure_identity, expiry_from, isoformat, unblock_owned_device
from app.backup import (
    apply_runtime_secret,
    build_backup_archive,
    extract_backup,
    restore_database,
    restore_lock,
    save_upload,
    update_env_secret,
)
from app.deps import current_admin, get_session, require_admin
from app.ratelimit import enforce_rate_limit
from app.fcm import dispatch_announcement
from app.links import normalize_support_url
from app.models import (
    AdminUser,
    Announcement,
    Device,
    DeviceLinkCode,
    DnsPreset,
    Faq,
    GuestDeviceGrant,
    RoutedSite,
    Server,
    Setting,
    SubscriptionSource,
    SupportMessage,
    SupportTicket,
    ResellerRequest,
    User,
    UserReport,
    utcnow,
)
from app.parsers import parse_line
from app.schemas import (
    AdminLoginIn,
    AdminPasswordIn,
    AnnouncementIn,
    DnsPresetIn,
    FaqIn,
    ImportTextIn,
    ImportUrlIn,
    RoutedSiteIn,
    ServerIn,
    SettingsIn,
    TicketMessageIn,
    UserCreate,
    UserUpdate,
)
from app.security import create_token, hash_password, password_session_key, verify_password
from app.ssrf import assert_public_http_url
from app.subscriptions import apply_text, fetch_text, touch_source

router = APIRouter(prefix="/api/v1/admin")


def _admin_token(request: Request, admin: AdminUser) -> str:
    return create_token(
        secret=request.app.state.settings.secret_key,
        subject=str(admin.id),
        role="admin",
        username=admin.username,
        hours=12,
        token_version=int(admin.token_version or 0),
    )


async def _put_setting(session: AsyncSession, key: str, value: str) -> None:
    row = await session.get(Setting, key)
    if row is None:
        session.add(Setting(key=key, value=value))
    else:
        row.value = value


@router.post("/login")
async def login(body: AdminLoginIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    enforce_rate_limit(request, "admin-login", 8)
    admin = await session.scalar(select(AdminUser).where(AdminUser.username == body.username.strip()))
    if admin is None or not verify_password(body.password, admin.password_hash):
        raise HTTPException(status_code=401, detail="نام کاربری یا رمز عبور مدیر نادرست است")
    return {"access_token": _admin_token(request, admin), "token_type": "bearer", "username": admin.username}


@router.post("/password")
async def change_password(
    body: AdminPasswordIn,
    request: Request,
    admin: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    if not verify_password(body.current_password, admin.password_hash):
        raise HTTPException(status_code=401, detail="رمز فعلی مدیر نادرست است")
    admin.password_hash = hash_password(body.new_password, request.app.state.settings.bcrypt_rounds)
    admin.token_version = int(admin.token_version or 0) + 1
    await session.flush()
    return {"access_token": _admin_token(request, admin), "token_type": "bearer", "username": admin.username}


@router.get("/stats")
async def stats(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    since = utcnow() - timedelta(minutes=5)
    users = await session.scalar(select(func.count()).select_from(User)) or 0
    active = await session.scalar(select(func.count()).select_from(User).where(User.is_active.is_(True))) or 0
    servers = await session.scalar(select(func.count()).select_from(Server)) or 0
    online = await session.scalar(
        select(func.count()).select_from(Device).where(Device.is_revoked.is_(False), Device.last_seen >= since)
    ) or 0
    tickets = await session.scalar(
        select(func.count()).select_from(SupportTicket).where(SupportTicket.status == "open")
    ) or 0
    return {
        "users": users,
        "active_users": active,
        "servers": servers,
        "devices_online": online,
        "open_tickets": tickets,
    }


@router.get("/users")
async def list_users(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(User).order_by(User.id.desc()))).all()
    users = []
    for row in rows:
        payload = admin_user_payload(row)
        bound = await session.scalar(
            select(func.count()).select_from(Device).where(Device.user_id == row.id, Device.is_revoked.is_(False))
        )
        payload["bound_devices"] = int(bound or 0)
        users.append(payload)
    return {"users": users}


@router.post("/users")
async def create_user(
    body: UserCreate,
    request: Request,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    username = body.username.strip()
    if username.lower() == "guest":
        raise HTTPException(status_code=400, detail="این نام کاربری رزرو شده است")
    if await session.scalar(select(User).where(User.username == username)):
        raise HTTPException(status_code=409, detail="این نام کاربری وجود دارد")
    limit = None if body.unlimited else bytes_from_gb(body.traffic_limit_gb)
    user = User(
        username=username,
        password_hash=hash_password(body.password, request.app.state.settings.bcrypt_rounds),
        expires_at=expiry_from(body.expiry_days, body.expires_at),
        traffic_limit_bytes=limit,
        used_bytes=0,
        max_devices=body.max_devices,
        is_active=body.is_active,
        is_guest=False,
        masked_ip=body.masked_ip.strip(),
        note=body.note,
        subscription_key="",
        referral_code="",
        created_at=utcnow(),
    )
    session.add(user)
    await session.flush()
    await ensure_identity(session, user)
    return admin_user_payload(user)


@router.put("/users/{user_id}")
async def update_user(
    user_id: int,
    body: UserUpdate,
    request: Request,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    user = await session.get(User, user_id)
    if user is None:
        raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
    if body.password:
        user.password_hash = hash_password(body.password, request.app.state.settings.bcrypt_rounds)
        # Revoke every existing session, as reset-devices does. The marker also prevents
        # an old token from working again if the same device later signs in.
        await session.execute(delete(Device).where(Device.user_id == user.id))
        await session.execute(
            delete(DeviceLinkCode).where(DeviceLinkCode.user_id == user.id, DeviceLinkCode.used_at.is_(None))
        )
        # Prevent a stale lifetime counter from being charged again after the next login.
        await session.execute(
            update(User)
            .where(User.id == user.id)
            .values(traffic_reset_epoch=func.coalesce(User.traffic_reset_epoch, 0) + 1)
        )
        await session.refresh(user, attribute_names=["traffic_reset_epoch"])
        key = password_session_key(user.id)
        marker = await session.get(Setting, key)
        if marker is None:
            session.add(Setting(key=key, value="1"))
        else:
            marker.value = "1"
    if body.expires_at is not None or body.expiry_days is not None:
        user.expires_at = expiry_from(body.expiry_days, body.expires_at)
    if body.unlimited is True:
        user.traffic_limit_bytes = None
    elif body.traffic_limit_gb is not None:
        user.traffic_limit_bytes = bytes_from_gb(body.traffic_limit_gb)
    if body.max_devices is not None:
        user.max_devices = body.max_devices
    if body.is_active is not None:
        user.is_active = body.is_active
    if body.note is not None:
        user.note = body.note
    if body.masked_ip is not None:
        user.masked_ip = body.masked_ip.strip()
    await ensure_identity(session, user)
    return admin_user_payload(user)


@router.post("/users/{user_id}/reset-devices")
async def reset_devices(
    user_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    user = await session.get(User, user_id)
    if user is None:
        raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
    devices = (await session.scalars(select(Device).where(Device.user_id == user.id))).all()
    for device in devices:
        await session.delete(device)
    # The phone keeps its lifetime counters. Bumping the epoch makes the client
    # restart them (and makes the server ignore reports minted before the reset),
    # so logging in again without "logout" cannot recharge the old traffic.
    user.traffic_reset_epoch = int(user.traffic_reset_epoch or 0) + 1
    payload = admin_user_payload(user)
    payload["bound_devices"] = 0
    payload["unbound"] = len(devices)
    return payload


@router.post("/users/{user_id}/reset-traffic")
async def reset_traffic(
    user_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    user = await session.get(User, user_id)
    if user is None:
        raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
    user.used_bytes = 0
    user.traffic_reset_epoch = int(user.traffic_reset_epoch or 0) + 1
    devices = (await session.scalars(select(Device).where(Device.user_id == user.id))).all()
    for device in devices:
        device.upload_bytes = 0
        device.download_bytes = 0
        # Keep the high-water mark so the next lifetime heartbeat cannot recharge old bytes.
    return admin_user_payload(user)


@router.delete("/users/{user_id}")
async def delete_user(
    user_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    user = await session.get(User, user_id)
    if user is None:
        raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
    await session.execute(update(User).where(User.referred_by_id == user.id).values(referred_by_id=None))
    ticket_ids = (await session.scalars(select(SupportTicket.id).where(SupportTicket.user_id == user.id))).all()
    if ticket_ids:
        await session.execute(delete(SupportMessage).where(SupportMessage.ticket_id.in_(ticket_ids)))
    await session.execute(delete(SupportTicket).where(SupportTicket.user_id == user.id))
    await session.execute(delete(DeviceLinkCode).where(DeviceLinkCode.user_id == user.id))
    await session.execute(delete(Device).where(Device.user_id == user.id))
    await session.execute(delete(GuestDeviceGrant).where(GuestDeviceGrant.user_id == user.id))
    await session.execute(delete(ResellerRequest).where(ResellerRequest.user_id == user.id))
    await session.execute(delete(Setting).where(Setting.key == password_session_key(user.id)))
    await session.delete(user)
    return {"ok": True}


def _server_out(row: Server) -> dict:
    return {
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
        "is_active": row.is_active,
        "sort_order": row.sort_order,
    }


def _fill_server(body: ServerIn) -> dict:
    parsed = parse_line(body.config_uri)
    host = body.host.strip() or (parsed.host if parsed else "")
    port = body.port or (parsed.port if parsed else 0)
    if not host or port <= 0:
        raise HTTPException(status_code=400, detail="آدرس یا پورت سرور از روی لینک خوانده نشد")
    return {
        "name": body.name.strip(),
        "country_code": (body.country_code or (parsed.country_code if parsed else "UN")).upper()[:8],
        "country_name": body.country_name or (parsed.country_name if parsed else ""),
        "operator_tag": body.operator_tag or (parsed.operator_tag if parsed else ""),
        "is_dedicated": body.is_dedicated or bool(parsed and parsed.is_dedicated),
        "is_ai": body.is_ai,
        "is_recommended": body.is_recommended,
        "config_uri": body.config_uri.strip(),
        "host": host[:255],
        "port": port,
        "masked_ip": body.masked_ip.strip() or (parsed.masked_ip if parsed else ""),
        "protocol": parsed.protocol if parsed else "unknown",
        "is_active": body.is_active,
        "sort_order": body.sort_order,
        "fingerprint": hashlib.sha256(body.config_uri.strip().encode("utf-8")).hexdigest(),
    }


@router.get("/servers")
async def list_servers(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(Server).order_by(Server.sort_order, Server.id))).all()
    return {"servers": [_server_out(row) for row in rows]}


@router.post("/servers")
async def create_server(
    body: ServerIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    fields = _fill_server(body)
    if await session.scalar(select(Server).where(Server.fingerprint == fields["fingerprint"])):
        raise HTTPException(status_code=409, detail="این کانفیگ قبلاً ثبت شده است")
    row = Server(**fields, created_at=utcnow())
    session.add(row)
    await session.flush()
    return _server_out(row)


@router.put("/servers/{server_id}")
async def update_server(
    server_id: int,
    body: ServerIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Server, server_id)
    if row is None:
        raise HTTPException(status_code=404, detail="سرور پیدا نشد")
    fields = _fill_server(body)
    other = await session.scalar(select(Server).where(Server.fingerprint == fields["fingerprint"]))
    if other is not None and other.id != row.id:
        raise HTTPException(status_code=409, detail="این کانفیگ قبلاً ثبت شده است")
    for key, value in fields.items():
        setattr(row, key, value)
    return _server_out(row)


@router.delete("/servers")
async def delete_all_servers(
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    result = await session.execute(delete(Server))
    return {"ok": True, "deleted": int(result.rowcount or 0)}


@router.delete("/servers/{server_id}")
async def delete_server(
    server_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Server, server_id)
    if row is None:
        raise HTTPException(status_code=404, detail="سرور پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.post("/servers/import-text")
async def import_text(
    body: ImportTextIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    return await apply_text(session, body.text)


@router.post("/servers/import-url")
async def import_url(
    body: ImportUrlIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    try:
        assert_public_http_url(body.url)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail="آدرس اشتراک مجاز نیست") from exc
    try:
        text = await fetch_text(body.url)
    except Exception as exc:
        raise HTTPException(status_code=400, detail="دریافت اشتراک ناموفق بود") from exc
    source = SubscriptionSource(name=(body.name or body.url)[:160], url=body.url, created_at=utcnow())
    session.add(source)
    await session.flush()
    result = await apply_text(session, text, source.id)
    touch_source(source)
    result["subscription_id"] = source.id
    return result


@router.get("/subscriptions")
async def list_subscriptions(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(SubscriptionSource).order_by(SubscriptionSource.id.desc()))).all()
    return {
        "subscriptions": [
            {
                "id": row.id,
                "name": row.name,
                "url": row.url,
                "last_synced_at": isoformat(row.last_synced_at),
                "last_error": row.last_error,
            }
            for row in rows
        ]
    }


@router.post("/subscriptions/{sub_id}/sync")
async def sync_subscription(
    sub_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    source = await session.get(SubscriptionSource, sub_id)
    if source is None:
        raise HTTPException(status_code=404, detail="اشتراک پیدا نشد")
    try:
        text = await fetch_text(source.url)
        result = await apply_text(session, text, source.id)
        touch_source(source)
    except Exception as exc:
        touch_source(source, exc.__class__.__name__)
        raise HTTPException(status_code=400, detail="همگام‌سازی اشتراک ناموفق بود") from exc
    return result


@router.delete("/subscriptions")
async def delete_all_subscriptions(
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    configs = await session.execute(delete(Server).where(Server.subscription_id.is_not(None)))
    sources = await session.execute(delete(SubscriptionSource))
    return {
        "ok": True,
        "deleted": int(sources.rowcount or 0),
        "deleted_configs": int(configs.rowcount or 0),
    }


@router.delete("/subscriptions/{sub_id}")
async def delete_subscription(
    sub_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    source = await session.get(SubscriptionSource, sub_id)
    if source is None:
        raise HTTPException(status_code=404, detail="اشتراک پیدا نشد")
    configs = await session.execute(delete(Server).where(Server.subscription_id == sub_id))
    await session.delete(source)
    return {"ok": True, "deleted_configs": int(configs.rowcount or 0)}


@router.get("/devices")
async def list_devices(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(Device).order_by(Device.last_seen.desc()))).all()
    payload = []
    for row in rows:
        user = await session.get(User, row.user_id)
        used = (row.upload_bytes or 0) + (row.download_bytes or 0)
        payload.append(
            {
                "id": row.id,
                "user_id": row.user_id,
                "username": user.username if user else "",
                "device_id": row.device_id,
                "device_model": row.device_model,
                "used_mb": round(used / (1024 * 1024), 1),
                "is_revoked": row.is_revoked,
                "last_seen": isoformat(row.last_seen),
            }
        )
    return {"devices": payload}


@router.post("/devices/{device_id}/revoke")
async def revoke_device(
    device_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Device, device_id)
    if row is None:
        raise HTTPException(status_code=404, detail="دستگاه پیدا نشد")
    row.is_revoked = True
    return {"ok": True}


@router.post("/devices/{device_id}/unblock")
async def unblock_device(
    device_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Device, device_id)
    if row is None:
        raise HTTPException(status_code=404, detail="دستگاه پیدا نشد")
    user = await session.get(User, row.user_id)
    if user is None:
        raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
    await unblock_owned_device(session, user, row)
    return {"ok": True, "is_revoked": row.is_revoked}


@router.delete("/devices/{device_id}")
async def delete_device(
    device_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Device, device_id)
    if row is None:
        raise HTTPException(status_code=404, detail="دستگاه پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/link-codes")
async def list_codes(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(DeviceLinkCode).order_by(DeviceLinkCode.id.desc()).limit(100))).all()
    return {
        "codes": [
            {
                "id": row.id,
                "user_id": row.user_id,
                "code": row.code,
                "expires_at": isoformat(row.expires_at),
                "used_at": isoformat(row.used_at),
                "used_by_device_id": row.used_by_device_id,
            }
            for row in rows
        ]
    }


def _announce(row: Announcement) -> dict:
    return {
        "id": row.id,
        "title": row.title,
        "body": row.body,
        "is_special": row.is_special,
        "jalali_date": row.jalali_date,
        "is_active": row.is_active,
        "created_at": isoformat(row.created_at),
    }


@router.get("/announcements")
async def list_news(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(Announcement).order_by(Announcement.id.desc()))).all()
    return {"items": [_announce(row) for row in rows]}


@router.post("/announcements")
async def create_news(
    body: AnnouncementIn,
    request: Request,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = Announcement(
        title=body.title.strip(),
        body=body.body,
        is_special=body.is_special,
        jalali_date=body.jalali_date,
        is_active=body.is_active,
        created_at=utcnow(),
    )
    session.add(row)
    await session.flush()
    payload = _announce(row)
    if row.is_active:
        await request.app.state.hub.publish(payload)
        await _push_announcement(session, payload)
    return payload


@router.put("/announcements/{item_id}")
async def update_news(
    item_id: int,
    body: AnnouncementIn,
    request: Request,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Announcement, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="خبر پیدا نشد")
    row.title = body.title.strip()
    row.body = body.body
    row.is_special = body.is_special
    row.jalali_date = body.jalali_date
    row.is_active = body.is_active
    payload = _announce(row)
    if row.is_active:
        await request.app.state.hub.publish(payload)
        await _push_announcement(session, payload)
    return payload


async def _push_announcement(session: AsyncSession, payload: dict) -> None:
    tokens = (
        await session.scalars(
            select(Device.push_token).where(Device.is_revoked.is_(False), Device.push_token != "")
        )
    ).all()
    invalid: list[str] = []
    await dispatch_announcement([token for token in tokens if token], payload, invalid)
    if invalid:
        # Forget tokens FCM says are gone (uninstalled app or rotated token).
        await session.execute(update(Device).where(Device.push_token.in_(invalid)).values(push_token=""))


@router.delete("/announcements/{item_id}")
async def delete_news(
    item_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Announcement, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="خبر پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/faqs")
async def list_faqs(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(Faq).order_by(Faq.sort_order, Faq.id))).all()
    return {
        "items": [
            {
                "id": row.id,
                "question": row.question,
                "answer": row.answer,
                "sort_order": row.sort_order,
                "is_active": row.is_active,
            }
            for row in rows
        ]
    }


@router.post("/faqs")
async def create_faq(
    body: FaqIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = Faq(question=body.question.strip(), answer=body.answer, sort_order=body.sort_order, is_active=body.is_active)
    session.add(row)
    await session.flush()
    return {"id": row.id, "question": row.question, "answer": row.answer, "sort_order": row.sort_order, "is_active": row.is_active}


@router.put("/faqs/{item_id}")
async def update_faq(
    item_id: int,
    body: FaqIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Faq, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="سؤال پیدا نشد")
    row.question = body.question.strip()
    row.answer = body.answer
    row.sort_order = body.sort_order
    row.is_active = body.is_active
    return {"id": row.id, "question": row.question, "answer": row.answer, "sort_order": row.sort_order, "is_active": row.is_active}


@router.delete("/faqs/{item_id}")
async def delete_faq(
    item_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(Faq, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="سؤال پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/support/tickets")
async def admin_tickets(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(SupportTicket).order_by(SupportTicket.updated_at.desc()))).all()
    payload = []
    for row in rows:
        await session.refresh(row, attribute_names=["messages"])
        user = await session.get(User, row.user_id)
        payload.append(
            {
                "id": row.id,
                "user_id": row.user_id,
                "username": user.username if user else "",
                "topic": row.topic,
                "status": row.status,
                "updated_at": isoformat(row.updated_at),
                "messages": [
                    {"id": item.id, "sender": item.sender, "body": item.body, "created_at": isoformat(item.created_at)}
                    for item in sorted(row.messages, key=lambda item: item.id)
                ],
            }
        )
    return {"tickets": payload}


@router.post("/support/tickets/{ticket_id}/reply")
async def admin_reply(
    ticket_id: int,
    body: TicketMessageIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    ticket = await session.get(SupportTicket, ticket_id)
    if ticket is None:
        raise HTTPException(status_code=404, detail="گفتگو پیدا نشد")
    session.add(SupportMessage(ticket_id=ticket.id, sender="admin", body=body.body.strip(), created_at=utcnow()))
    ticket.updated_at = utcnow()
    ticket.status = "answered"
    return {"ok": True}


@router.post("/support/tickets/{ticket_id}/close")
async def close_ticket(
    ticket_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    ticket = await session.get(SupportTicket, ticket_id)
    if ticket is None:
        raise HTTPException(status_code=404, detail="گفتگو پیدا نشد")
    ticket.status = "closed"
    ticket.updated_at = utcnow()
    return {"ok": True}


def _dns(row: DnsPreset) -> dict:
    return {
        "id": row.id,
        "name": row.name,
        "group_name": row.group_name,
        "primary_ip": row.primary_ip,
        "secondary_ip": row.secondary_ip,
        "is_active": row.is_active,
        "sort_order": row.sort_order,
    }


@router.get("/dns")
async def list_dns(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(DnsPreset).order_by(DnsPreset.sort_order, DnsPreset.id))).all()
    return {"presets": [_dns(row) for row in rows]}


@router.post("/dns")
async def create_dns(
    body: DnsPresetIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = DnsPreset(
        name=body.name.strip(),
        group_name=body.group_name.strip() or "general",
        primary_ip=body.primary_ip.strip(),
        secondary_ip=body.secondary_ip.strip(),
        is_active=body.is_active,
        sort_order=body.sort_order,
    )
    session.add(row)
    await session.flush()
    return _dns(row)


@router.put("/dns/{item_id}")
async def update_dns(
    item_id: int,
    body: DnsPresetIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(DnsPreset, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="DNS پیدا نشد")
    row.name = body.name.strip()
    row.group_name = body.group_name.strip() or "general"
    row.primary_ip = body.primary_ip.strip()
    row.secondary_ip = body.secondary_ip.strip()
    row.is_active = body.is_active
    row.sort_order = body.sort_order
    await session.flush()
    return _dns(row)


@router.delete("/dns/{item_id}")
async def delete_dns(
    item_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(DnsPreset, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="DNS پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/sites")
async def list_sites(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(RoutedSite).order_by(RoutedSite.sort_order, RoutedSite.id))).all()
    return {
        "sites": [
            {"id": row.id, "title": row.title, "domain": row.domain, "is_active": row.is_active, "sort_order": row.sort_order}
            for row in rows
        ]
    }


@router.post("/sites")
async def create_site(
    body: RoutedSiteIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = RoutedSite(
        title=body.title.strip(),
        domain=body.domain.strip().lower(),
        is_active=body.is_active,
        sort_order=body.sort_order,
    )
    session.add(row)
    await session.flush()
    return {"id": row.id, "title": row.title, "domain": row.domain, "is_active": row.is_active}


@router.delete("/sites/{item_id}")
async def delete_site(
    item_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(RoutedSite, item_id)
    if row is None:
        raise HTTPException(status_code=404, detail="سایت پیدا نشد")
    await session.delete(row)
    return {"ok": True}


def _report_out(row: UserReport) -> dict:
    return {
        "id": row.id,
        "report_type": row.report_type,
        "summary": row.summary,
        "logs": row.logs,
        "device_model": row.device_model,
        "android_version": row.android_version,
        "app_version": row.app_version,
        "username": row.username,
        "created_at": isoformat(row.created_at),
    }


@router.get("/reports")
async def list_reports(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(UserReport).order_by(UserReport.id.desc()))).all()
    return {"reports": [_report_out(row) for row in rows]}


@router.delete("/reports")
async def delete_all_reports(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    result = await session.execute(delete(UserReport))
    return {"ok": True, "deleted": int(result.rowcount or 0)}


@router.delete("/reports/{report_id}")
async def delete_report(
    report_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(UserReport, report_id)
    if row is None:
        raise HTTPException(status_code=404, detail="گزارش پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/settings")
async def get_settings(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    async def value(key: str, default: str = "") -> str:
        row = await session.get(Setting, key)
        return row.value if row is not None else default

    guest_flag = await value("guest_enabled", "")
    if guest_flag == "":
        guest_flag = await value("guest_login_enabled", "1")
    try:
        quota = float(await value("guest_quota_gb", "2") or 2)
    except ValueError:
        quota = 2.0
    try:
        days = int(float(await value("guest_days", "2") or 2))
    except ValueError:
        days = 2
    return {
        "guest_login_enabled": guest_flag == "1",
        "guest_enabled": guest_flag == "1",
        "guest_quota_gb": quota,
        "guest_days": days,
        "purchase_url": await value("purchase_url"),
        "support_url": await value("support_url"),
        "support_whatsapp_url": await value("support_whatsapp_url"),
        "support_telegram_url": await value("support_telegram_url"),
        "support_instagram_url": await value("support_instagram_url"),
        "reseller_url": await value("reseller_url"),
        "brand": "SolanVPN",
    }


@router.put("/settings")
async def put_settings(
    body: SettingsIn,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    enabled = body.guest_enabled if body.guest_enabled is not None else body.guest_login_enabled
    if enabled is None:
        raise HTTPException(status_code=400, detail="وضعیت ورود مهمان لازم است")
    await _put_setting(session, "guest_login_enabled", "1" if enabled else "0")
    await _put_setting(session, "guest_enabled", "1" if enabled else "0")
    if body.guest_quota_gb is not None:
        await _put_setting(session, "guest_quota_gb", str(max(0.0, float(body.guest_quota_gb))))
    if body.guest_days is not None:
        await _put_setting(session, "guest_days", str(max(0, int(body.guest_days))))
    await _put_setting(session, "purchase_url", body.purchase_url.strip())
    await _put_setting(session, "support_url", body.support_url.strip())
    if body.support_whatsapp_url is not None:
        await _put_setting(session, "support_whatsapp_url", normalize_support_url(body.support_whatsapp_url, "whatsapp"))
    if body.support_telegram_url is not None:
        await _put_setting(session, "support_telegram_url", normalize_support_url(body.support_telegram_url, "telegram"))
    if body.support_instagram_url is not None:
        await _put_setting(session, "support_instagram_url", normalize_support_url(body.support_instagram_url, "instagram"))
    if body.reseller_url is not None:
        await _put_setting(session, "reseller_url", body.reseller_url.strip())
    return {"ok": True}


@router.get("/reseller-requests")
async def list_reseller_requests(_: AdminUser = Depends(current_admin), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (await session.scalars(select(ResellerRequest).order_by(ResellerRequest.id.desc()))).all()
    return {
        "requests": [
            {
                "id": row.id,
                "user_id": row.user_id,
                "username": row.username,
                "device_model": row.device_model,
                "note": row.note,
                "status": row.status,
                "created_at": isoformat(row.created_at),
            }
            for row in rows
        ]
    }


@router.delete("/reseller-requests/{request_id}")
async def delete_reseller_request(
    request_id: int,
    _: AdminUser = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.get(ResellerRequest, request_id)
    if row is None:
        raise HTTPException(status_code=404, detail="درخواست پیدا نشد")
    await session.delete(row)
    return {"ok": True}


@router.get("/backup/download")
async def download_backup(request: Request, _: AdminUser = Depends(current_admin)) -> FileResponse:
    archive, filename = build_backup_archive(request.app.state.settings)
    return FileResponse(
        path=archive,
        media_type="application/zip",
        filename=filename,
        headers={
            "Cache-Control": "no-store",
            "Content-Disposition": f'attachment; filename="{filename}"',
        },
        background=BackgroundTask(shutil.rmtree, archive.parent, True),
    )


@router.post("/backup/restore")
async def restore_backup(
    request: Request,
    file: UploadFile = File(...),
    _: None = Depends(require_admin),
) -> dict:
    declared = request.headers.get("content-length")
    if declared and declared.isdigit() and int(declared) > 64 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="حجم فایل بکاپ بیشتر از ۵۰ مگابایت است")
    async with restore_lock(request):
        work = None
        try:
            work = Path(tempfile.mkdtemp(prefix="solanvpn-restore-"))
            uploaded = work / "upload.zip"
            await save_upload(file, uploaded)
            restored_db, meta = extract_backup(uploaded, work)
            counts = await restore_database(request, restored_db)
            secret = str(meta.get("jwt_secret") or "").strip()
            jwt_updated = False
            if secret:
                apply_runtime_secret(request, secret)
                update_env_secret(secret)
                jwt_updated = True
            return {
                "ok": True,
                "restored_users": counts["users"],
                "restored_servers": counts["servers"],
                "restored_admins": counts["admins"],
                "jwt_secret_updated": jwt_updated,
                "relogin_required": True,
            }
        finally:
            if work is not None:
                shutil.rmtree(work, ignore_errors=True)
