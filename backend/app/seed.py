"""Idempotent first-run data: admin, optional demo account, news and FAQ."""

from __future__ import annotations

from datetime import timedelta
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.account import bytes_from_gb
from app.config import Settings
from app.account import ensure_identity
from app.jalali import format_jalali
from app.models import AdminUser, DnsPreset, Faq, RoutedSite, Setting, User, utcnow
from app.security import hash_password


async def seed(factory: async_sessionmaker[AsyncSession], settings: Settings) -> None:
    async with factory() as session:
        admin = await session.scalar(select(AdminUser).where(AdminUser.username == settings.admin_username))
        if admin is None:
            if not settings.admin_password:
                raise RuntimeError("SOLAN_ADMIN_PASSWORD must be set before the first start")
            session.add(
                AdminUser(
                    username=settings.admin_username,
                    password_hash=hash_password(settings.admin_password, settings.bcrypt_rounds),
                    created_at=utcnow(),
                )
            )
        if await session.get(Setting, "guest_login_enabled") is None:
            session.add(Setting(key="guest_login_enabled", value="1"))
        if await session.get(Setting, "guest_enabled") is None:
            session.add(Setting(key="guest_enabled", value="1"))
        if await session.get(Setting, "guest_quota_gb") is None:
            session.add(Setting(key="guest_quota_gb", value="2"))
        if await session.get(Setting, "guest_days") is None:
            session.add(Setting(key="guest_days", value="2"))
        if await session.get(Setting, "purchase_url") is None:
            session.add(Setting(key="purchase_url", value="https://t.me/solanvpn"))
        if await session.get(Setting, "support_url") is None:
            session.add(Setting(key="support_url", value="https://t.me/solanvpn"))
        for key in ("support_whatsapp_url", "support_telegram_url", "support_instagram_url", "reseller_url"):
            if await session.get(Setting, key) is None:
                session.add(Setting(key=key, value=""))
        await _seed_catalog(session)
        if settings.seed_demo:
            await _seed_demo(session, settings)
        await session.commit()


CURATED_DNS = [
    ("شکن (تحریم‌شکن)", "sanction", "178.22.122.100", "185.51.200.2", 1),
    ("الکترو (گیم و تحریم‌شکن)", "game", "78.157.42.100", "78.157.42.101", 2),
    ("رادار گیم (کاهش پینگ بازی)", "game", "10.202.10.10", "10.202.10.11", 3),
    ("۴۰۳ آنلاین (تحریم‌شکن و برنامه‌نویسی)", "sanction", "10.202.10.202", "10.202.10.102", 4),
    ("بگذر (تحریم‌شکن)", "sanction", "185.55.226.26", "185.55.225.25", 5),
    ("کلودفلر (پرسرعت جهانی)", "general", "1.1.1.1", "1.0.0.1", 6),
    ("گوگل (پایدار جهانی)", "general", "8.8.8.8", "8.8.4.4", 7),
    ("ادگارد (مسدودسازی تبلیغات)", "general", "94.140.14.14", "94.140.15.15", 8),
    ("Quad9 (امنیت و حریم خصوصی)", "general", "9.9.9.9", "149.112.112.112", 9),
]

_OLD_DNS_NAMES = {
    "1.1.1.1": {"کلودفلر", "Cloudflare"},
    "8.8.8.8": {"گوگل", "Google"},
    "9.9.9.9": {"Quad9"},
}


async def ensure_curated_dns(session) -> None:
    rows = (await session.scalars(select(DnsPreset))).all()
    by_primary = {row.primary_ip: row for row in rows}
    for name, group, primary, secondary, order in CURATED_DNS:
        existing = by_primary.get(primary)
        if existing is None:
            session.add(
                DnsPreset(
                    name=name,
                    group_name=group,
                    primary_ip=primary,
                    secondary_ip=secondary,
                    is_active=True,
                    sort_order=order,
                )
            )
            continue
        if existing.name in _OLD_DNS_NAMES.get(primary, set()):
            existing.name = name
            existing.group_name = group
            existing.secondary_ip = secondary
            existing.sort_order = order


async def _seed_catalog(session) -> None:
    await ensure_curated_dns(session)
    site_count = await session.scalar(select(func.count()).select_from(RoutedSite))
    if not site_count:
        session.add_all(
            [
                RoutedSite(title="گوگل", domain="google.com", is_active=True, sort_order=1),
                RoutedSite(title="ویکی‌پدیا", domain="wikipedia.org", is_active=True, sort_order=2),
            ]
        )


async def _seed_demo(session: AsyncSession, settings: Settings) -> None:
    existing = await session.scalar(select(User).where(User.username == "hcentury"))
    if existing is None:
        session.add(
            User(
                username="hcentury",
                password_hash=hash_password("123456", settings.bcrypt_rounds),
                expires_at=utcnow() + timedelta(days=346),
                traffic_limit_bytes=None,
                used_bytes=0,
                max_devices=3,
                is_active=True,
                is_guest=False,
                masked_ip="89.**.**.147",
                note="کاربر نمونه",
                subscription_key="SOL-MDNH-JKGD-46ET",
                referral_code="AG12345",
                created_at=utcnow(),
            )
        )

    faq_count = await session.scalar(select(func.count()).select_from(Faq))
    if not faq_count:
        session.add_all(
            [
                Faq(
                    question="چگونه اتصال بهتری داشته باشیم؟",
                    answer=(
                        "برای اتصال بهتر در صفحهٔ سرورها دکمهٔ «اتصال به کم‌پینگ‌ترین سرور» را بزنید. "
                        "برنامه پینگ واقعی سرورها را اندازه می‌گیرد و فقط به سروری وصل می‌شود که پاسخ داده باشد."
                    ),
                    sort_order=1,
                    is_active=True,
                ),
                Faq(
                    question="تمدید اکانت به چه صورت است؟",
                    answer=(
                        "پس از پایان روزهای باقی‌مانده، تمدید از طریق پشتیبانی انجام می‌شود "
                        "و مدیر در پنل تاریخ انقضا یا سقف حجم را به‌روز می‌کند."
                    ),
                    sort_order=2,
                    is_active=True,
                ),
            ]
        )
    # Touch the helper so a fresh database still has a valid Jalali example available to admins.
    _ = format_jalali(utcnow())
    _ = bytes_from_gb
