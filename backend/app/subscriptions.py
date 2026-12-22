"""Fetch remote subscriptions and upsert parsed servers."""

from __future__ import annotations

import httpx
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Server, SubscriptionSource, utcnow
from app.parsers import ParsedLink, parse_subscription
from app.ssrf import assert_public_http_url


async def fetch_text(url: str, timeout: float = 20.0, transport: httpx.BaseTransport | httpx.AsyncBaseTransport | None = None) -> str:
    current = url
    async with httpx.AsyncClient(timeout=timeout, follow_redirects=False, trust_env=False, transport=transport) as client:
        for _ in range(4):
            assert_public_http_url(current)
            response = await client.get(current)
            if response.is_redirect:
                location = response.headers.get("location") or ""
                if not location:
                    raise ValueError("redirect without location")
                current = str(response.url.join(location))
                continue
            response.raise_for_status()
            text = response.text
            if len(text) > 2_000_000:
                raise ValueError("subscription is too large")
            return text
    raise ValueError("too many redirects")


async def upsert_link(
    session: AsyncSession,
    item: ParsedLink,
    subscription_id: int | None,
) -> str:
    existing = await session.scalar(select(Server).where(Server.fingerprint == item.fingerprint))
    if existing is None:
        session.add(
            Server(
                name=item.name[:160],
                country_code=item.country_code[:8],
                country_name=item.country_name[:80],
                operator_tag=item.operator_tag[:64],
                is_dedicated=item.is_dedicated,
                config_uri=item.uri,
                host=item.host[:255],
                port=item.port,
                masked_ip=item.masked_ip[:64],
        protocol=item.protocol[:32],
        is_active=True,
        is_ai=False,
        is_recommended=False,
        sort_order=0,
                fingerprint=item.fingerprint,
                subscription_id=subscription_id,
                created_at=utcnow(),
            )
        )
        return "imported"
    existing.name = item.name[:160]
    existing.country_code = item.country_code[:8]
    existing.country_name = item.country_name[:80]
    existing.operator_tag = item.operator_tag[:64]
    existing.is_dedicated = item.is_dedicated
    existing.config_uri = item.uri
    existing.host = item.host[:255]
    existing.port = item.port
    existing.masked_ip = item.masked_ip[:64]
    existing.protocol = item.protocol[:32]
    existing.subscription_id = subscription_id or existing.subscription_id
    return "updated"


async def apply_text(
    session: AsyncSession,
    text: str,
    subscription_id: int | None = None,
) -> dict:
    items, skipped = parse_subscription(text)
    imported = 0
    updated = 0
    for item in items:
        kind = await upsert_link(session, item, subscription_id)
        if kind == "imported":
            imported += 1
        else:
            updated += 1
    return {"imported": imported, "updated": updated, "skipped": skipped, "parsed": len(items)}


def touch_source(source: SubscriptionSource, error: str = "") -> None:
    source.last_synced_at = utcnow()
    source.last_error = error[:500]
