"""Subscription-key login, device link codes, DNS presets, routes and support."""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import StreamingResponse
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.account import (
    account_payload,
    apply_referral,
    binding_id,
    ensure_identity,
    isoformat,
    register_device,
    require_device_model,
)
from app.links import normalize_support_url
from app.codes import new_link_code
from app.database import begin_immediate
from app.deps import current_user, get_session, guest_enabled
from app.ratelimit import enforce_rate_limit
from app.models import (
    Announcement,
    Device,
    DeviceLinkCode,
    DnsPreset,
    ResellerRequest,
    RoutedSite,
    Server,
    Setting,
    SupportMessage,
    SupportTicket,
    User,
    utcnow,
)
from app.schemas import KeyLoginIn, LinkLoginIn, PushTokenIn, ReferralIn, ResellerRequestIn, TicketIn, TicketMessageIn
from sqlalchemy import func
from app.security import create_token, user_password_stamp

router = APIRouter(prefix="/api/v1")
TOPICS = {"technical", "payment", "account", "feedback", "other", "agency"}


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


async def _setting(session: AsyncSession, key: str, default: str = "") -> str:
    row = await session.get(Setting, key)
    return row.value if row is not None else default


@router.get("/bootstrap")
async def bootstrap(request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    settings = request.app.state.settings
    servers = await session.scalar(select(Server.id))
    return {
        "brand": settings.brand_name,
        "version": settings.api_version,
        "guest_enabled": await guest_enabled(session),
        "purchase_url": await _setting(session, "purchase_url"),
        "support_url": await _setting(session, "support_url"),
        "support_whatsapp_url": normalize_support_url(await _setting(session, "support_whatsapp_url"), "whatsapp"),
        "support_telegram_url": normalize_support_url(await _setting(session, "support_telegram_url"), "telegram"),
        "support_instagram_url": normalize_support_url(await _setting(session, "support_instagram_url"), "instagram"),
        "reseller_url": await _setting(session, "reseller_url"),
        "has_servers": servers is not None,
        "dns": await _dns_payload(session),
    }


@router.post("/auth/key")
async def login_key(body: KeyLoginIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    enforce_rate_limit(request, "subscription-key", 12)
    key = body.subscription_key.strip().upper()
    await begin_immediate(session)
    user = await session.scalar(select(User).where(User.subscription_key == key))
    if user is None or user.is_guest:
        raise HTTPException(status_code=401, detail="کلید اشتراک معتبر نیست")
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


@router.post("/auth/link")
async def login_link(body: LinkLoginIn, request: Request, session: AsyncSession = Depends(get_session)) -> dict:
    enforce_rate_limit(request, "mobile-link", 5)
    code = body.code.strip()
    if not code.isdigit() or len(code) != 8:
        raise HTTPException(status_code=400, detail="کد اتصال باید ۸ رقم باشد")
    await begin_immediate(session)
    row = await session.scalar(select(DeviceLinkCode).where(DeviceLinkCode.code == code))
    if row is None or row.used_at is not None or row.expires_at <= utcnow():
        raise HTTPException(status_code=400, detail="کد اتصال معتبر نیست یا منقضی شده است")
    user = await session.get(User, row.user_id)
    if user is None or not user.is_active:
        raise HTTPException(status_code=403, detail="اشتراک این کد فعال نیست")
    consumed = await session.execute(
        update(DeviceLinkCode)
        .where(
            DeviceLinkCode.id == row.id,
            DeviceLinkCode.used_at.is_(None),
            DeviceLinkCode.expires_at > utcnow(),
        )
        .values(used_at=utcnow())
    )
    if consumed.rowcount != 1:
        raise HTTPException(status_code=400, detail="کد اتصال معتبر نیست یا منقضی شده است")
    device = await register_device(
        session,
        user,
        binding_id(body.device_fingerprint, body.device_id),
        require_device_model(body.device_model),
        body.os_version,
        body.app_version,
    )
    row.used_at = utcnow()
    row.used_by_device_id = device.device_id
    return {
        "access_token": _token(request, user, device.device_id),
        "token_type": "bearer",
        "account": account_payload(user),
    }


@router.post("/account/referral")
async def set_referral(
    body: ReferralIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    if user.referred_by_id:
        raise HTTPException(status_code=400, detail="کد معرف قبلاً برای این حساب ثبت شده است")
    await apply_referral(session, user, body.code)
    if not user.referred_by_id:
        raise HTTPException(status_code=400, detail="کد معرف ثبت نشد")
    return account_payload(user)


@router.post("/devices/link-code")
@router.post("/account/device-code")
async def create_link_code(
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    active = await session.scalar(
        select(func.count()).select_from(Device).where(Device.user_id == user.id, Device.is_revoked.is_(False))
    )
    if (active or 0) >= max(1, user.max_devices):
        raise HTTPException(status_code=409, detail="سقف دستگاه‌های مجاز پر شده است. ابتدا یک دستگاه را خارج کنید.")
    stale = (
        await session.scalars(
            select(DeviceLinkCode).where(DeviceLinkCode.user_id == user.id, DeviceLinkCode.used_at.is_(None))
        )
    ).all()
    for row in stale:
        await session.delete(row)
    code = new_link_code()
    for _ in range(8):
        if await session.scalar(select(DeviceLinkCode).where(DeviceLinkCode.code == code)) is None:
            break
        code = new_link_code()
    expires = utcnow() + timedelta(minutes=15)
    session.add(
        DeviceLinkCode(
            user_id=user.id,
            code=code,
            expires_at=expires,
            used_by_device_id="",
            created_at=utcnow(),
        )
    )
    return {"code": code, "expires_at": isoformat(expires)}


@router.post("/devices/push-token")
async def save_push_token(
    body: PushTokenIn,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    device_id = (getattr(request.state, "device_id", "") or "").strip()
    if not device_id:
        raise HTTPException(status_code=400, detail="دستگاه این نشست مشخص نیست")
    device = await session.scalar(select(Device).where(Device.user_id == user.id, Device.device_id == device_id))
    if device is None or device.is_revoked:
        raise HTTPException(status_code=404, detail="دستگاه پیدا نشد")
    token = body.token.strip()
    # One FCM token belongs to one app install. If this phone re-registered under a
    # new device row, drop the token from older rows so the phone is not pushed twice.
    await session.execute(
        update(Device)
        .where(Device.push_token == token, Device.id != device.id)
        .values(push_token="")
    )
    device.push_token = token
    device.last_seen = utcnow()
    return {"ok": True, "provider": body.provider or "fcm"}


@router.post("/devices/logout")
@router.post("/auth/logout")
async def logout_device(
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    device_id = (getattr(request.state, "device_id", "") or "").strip()
    if device_id:
        device = await session.scalar(select(Device).where(Device.user_id == user.id, Device.device_id == device_id))
        if device is not None and not device.is_revoked:
            await session.delete(device)
    return {"ok": True}


@router.post("/reseller-requests")
async def create_reseller_request(
    body: ResellerRequestIn,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    existing = await session.scalar(
        select(ResellerRequest).where(ResellerRequest.user_id == user.id, ResellerRequest.status == "open")
    )
    if existing is not None:
        return {"ok": True, "id": existing.id, "status": existing.status, "already": True}
    device_id = (getattr(request.state, "device_id", "") or "").strip()
    device = None
    if device_id:
        device = await session.scalar(select(Device).where(Device.user_id == user.id, Device.device_id == device_id))
    row = ResellerRequest(
        user_id=user.id,
        username=user.username,
        device_model=(body.device_model or (device.device_model if device else "") or "")[:128],
        note=(body.note or "").strip()[:500],
        status="open",
        created_at=utcnow(),
    )
    session.add(row)
    await session.flush()
    return {"ok": True, "id": row.id, "status": row.status, "already": False}


async def _dns_payload(session: AsyncSession) -> list[dict]:
    rows = (
        await session.scalars(
            select(DnsPreset).where(DnsPreset.is_active.is_(True)).order_by(DnsPreset.sort_order, DnsPreset.id)
        )
    ).all()
    return [
        {
            "id": row.id,
            "name": row.name,
            "group": row.group_name,
            "primary_ip": row.primary_ip,
            "secondary_ip": row.secondary_ip,
        }
        for row in rows
    ]


@router.get("/dns")
@router.get("/dns/presets")
async def dns_presets(session: AsyncSession = Depends(get_session)) -> dict:
    return {"presets": await _dns_payload(session)}


@router.get("/routes/sites")
async def routed_sites(_: User = Depends(current_user), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (
        await session.scalars(
            select(RoutedSite).where(RoutedSite.is_active.is_(True)).order_by(RoutedSite.sort_order, RoutedSite.id)
        )
    ).all()
    return {"sites": [{"id": row.id, "title": row.title, "domain": row.domain} for row in rows]}


def _ticket_out(ticket: SupportTicket) -> dict:
    messages = sorted(ticket.messages, key=lambda item: item.id)
    return {
        "id": ticket.id,
        "topic": ticket.topic,
        "status": ticket.status,
        "created_at": isoformat(ticket.created_at),
        "updated_at": isoformat(ticket.updated_at),
        "messages": [
            {"id": item.id, "sender": item.sender, "body": item.body, "created_at": isoformat(item.created_at)}
            for item in messages
        ],
    }


@router.get("/support/tickets")
async def list_tickets(user: User = Depends(current_user), session: AsyncSession = Depends(get_session)) -> dict:
    rows = (
        await session.scalars(
            select(SupportTicket).where(SupportTicket.user_id == user.id).order_by(SupportTicket.id.desc())
        )
    ).all()
    for row in rows:
        await session.refresh(row, attribute_names=["messages"])
    return {"online": True, "tickets": [_ticket_out(row) for row in rows]}


@router.post("/support/tickets")
async def open_ticket(
    body: TicketIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    topic = body.topic.strip().lower()
    if topic not in TOPICS:
        raise HTTPException(status_code=400, detail="موضوع پشتیبانی نامعتبر است")
    ticket = SupportTicket(user_id=user.id, topic=topic, status="open", created_at=utcnow(), updated_at=utcnow())
    session.add(ticket)
    await session.flush()
    session.add(SupportMessage(ticket_id=ticket.id, sender="user", body=body.body.strip(), created_at=utcnow()))
    await session.flush()
    await session.refresh(ticket, attribute_names=["messages"])
    return _ticket_out(ticket)


@router.post("/support/tickets/{ticket_id}/messages")
async def reply_ticket(
    ticket_id: int,
    body: TicketMessageIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    ticket = await session.get(SupportTicket, ticket_id)
    if ticket is None or ticket.user_id != user.id:
        raise HTTPException(status_code=404, detail="گفتگو پیدا نشد")
    if ticket.status == "closed":
        raise HTTPException(status_code=400, detail="این گفتگو بسته شده است")
    session.add(SupportMessage(ticket_id=ticket.id, sender="user", body=body.body.strip(), created_at=utcnow()))
    ticket.updated_at = utcnow()
    await session.flush()
    await session.refresh(ticket, attribute_names=["messages"])
    return _ticket_out(ticket)


def _announcement_event(row: Announcement) -> dict:
    return {
        "id": row.id,
        "title": row.title,
        "body": row.body,
        "is_special": row.is_special,
        "jalali_date": row.jalali_date,
        "created_at": isoformat(row.created_at),
    }


@router.get("/notifications/latest")
async def latest_notification(
    _: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    row = await session.scalar(
        select(Announcement).where(Announcement.is_active.is_(True)).order_by(Announcement.id.desc())
    )
    if row is None:
        return {"latest_id": 0, "item": None}
    return {"latest_id": row.id, "item": _announcement_event(row)}


@router.get("/notifications/stream")
@router.get("/announcements/stream")
async def notification_stream(
    request: Request,
    _: User = Depends(current_user),
) -> StreamingResponse:
    hub = request.app.state.hub
    queue = hub.subscribe()

    async def events():
        try:
            yield "event: hello\ndata: {}\n\n"
            while True:
                if await request.is_disconnected():
                    break
                try:
                    item = await asyncio.wait_for(queue.get(), timeout=15)
                except asyncio.TimeoutError:
                    yield ": keepalive\n\n"
                    continue
                yield f"event: announcement\ndata: {json.dumps(item, ensure_ascii=False)}\n\n"
        finally:
            hub.unsubscribe(queue)

    return StreamingResponse(
        events(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
