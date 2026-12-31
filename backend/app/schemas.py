"""Pydantic request models."""

from __future__ import annotations

from datetime import datetime

from pydantic import BaseModel, Field


class LoginIn(BaseModel):
    username: str = Field(min_length=1, max_length=64)
    password: str = Field(min_length=1, max_length=128)
    device_id: str = Field(default="", max_length=128)
    device_fingerprint: str = Field(default="", max_length=128)
    device_model: str = Field(default="Android", max_length=128)
    os_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)
    referral_code: str = ""


class KeyLoginIn(BaseModel):
    subscription_key: str = Field(min_length=8, max_length=64)
    device_id: str = Field(default="", max_length=128)
    device_fingerprint: str = Field(default="", max_length=128)
    device_model: str = Field(default="Android", max_length=128)
    os_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)
    referral_code: str = ""


class LinkLoginIn(BaseModel):
    code: str = Field(min_length=8, max_length=8)
    device_id: str = Field(default="", max_length=128)
    device_fingerprint: str = Field(default="", max_length=128)
    device_model: str = Field(default="Android", max_length=128)
    os_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)


class GuestIn(BaseModel):
    device_id: str = Field(default="", max_length=128)
    device_fingerprint: str = Field(default="", max_length=128)
    device_model: str = Field(default="Android", max_length=128)
    os_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)
    referral_code: str = ""


class ReferralIn(BaseModel):
    code: str = Field(min_length=4, max_length=32)


class PushTokenIn(BaseModel):
    token: str = Field(min_length=8, max_length=512)
    provider: str = "fcm"


class TicketIn(BaseModel):
    topic: str = Field(min_length=2, max_length=32)
    body: str = Field(min_length=1, max_length=4000)


class TicketMessageIn(BaseModel):
    body: str = Field(min_length=1, max_length=4000)


class HeartbeatIn(BaseModel):
    device_id: str = Field(min_length=1, max_length=128)
    device_model: str = Field(default="", max_length=128)
    os_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)
    upload_bytes: int = Field(default=0, ge=0)
    download_bytes: int = Field(default=0, ge=0)
    traffic_reset_epoch: int | None = Field(default=None, ge=0)


class ResellerRequestIn(BaseModel):
    note: str = Field(default="", max_length=500)
    device_model: str = Field(default="", max_length=128)


class AdminLoginIn(BaseModel):
    username: str = Field(min_length=1, max_length=64)
    password: str = Field(min_length=1, max_length=128)


class AdminPasswordIn(BaseModel):
    current_password: str = Field(min_length=1, max_length=128)
    new_password: str = Field(min_length=8, max_length=128)


class UserCreate(BaseModel):
    username: str = Field(min_length=3, max_length=32)
    password: str = Field(min_length=4, max_length=128)
    expiry_days: int | None = Field(default=30, ge=0, le=36500)
    expires_at: datetime | None = None
    traffic_limit_gb: float | None = Field(default=None, ge=0)
    unlimited: bool = True
    max_devices: int = Field(default=1, ge=1, le=100)
    is_active: bool = True
    note: str = ""
    masked_ip: str = ""


class UserUpdate(BaseModel):
    password: str | None = Field(default=None, min_length=4, max_length=128)
    expiry_days: int | None = Field(default=None, ge=0, le=36500)
    expires_at: datetime | None = None
    traffic_limit_gb: float | None = Field(default=None, ge=0)
    unlimited: bool | None = None
    max_devices: int | None = Field(default=None, ge=1, le=100)
    is_active: bool | None = None
    note: str | None = None
    masked_ip: str | None = None


class ServerIn(BaseModel):
    name: str = Field(min_length=1, max_length=160)
    country_code: str = "UN"
    country_name: str = ""
    operator_tag: str = ""
    is_dedicated: bool = False
    is_ai: bool = False
    is_recommended: bool = True
    config_uri: str = Field(min_length=1, max_length=20000)
    host: str = ""
    port: int = Field(default=443, ge=1, le=65535)
    masked_ip: str = ""
    is_active: bool = True
    sort_order: int = 0


class DnsPresetIn(BaseModel):
    name: str = Field(min_length=1, max_length=80)
    group_name: str = "general"
    primary_ip: str = Field(min_length=3, max_length=64)
    secondary_ip: str = ""
    is_active: bool = True
    sort_order: int = 0


class RoutedSiteIn(BaseModel):
    title: str = Field(min_length=1, max_length=120)
    domain: str = Field(min_length=3, max_length=255)
    is_active: bool = True
    sort_order: int = 0


class PanelSettingsIn(BaseModel):
    guest_login_enabled: bool
    purchase_url: str = ""
    support_url: str = ""
    support_whatsapp_url: str | None = None
    support_telegram_url: str | None = None
    support_instagram_url: str | None = None
    reseller_url: str | None = None


class ImportTextIn(BaseModel):
    text: str = Field(min_length=1, max_length=2_000_000)
    name: str = ""


class ImportUrlIn(BaseModel):
    # Empty is allowed: the panel then re-syncs the subscriptions already saved.
    url: str = Field(default="", max_length=2000)
    name: str = ""


class AnnouncementIn(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    body: str = ""
    is_special: bool = False
    jalali_date: str = ""
    is_active: bool = True


class FaqIn(BaseModel):
    question: str = Field(min_length=1, max_length=400)
    answer: str = ""
    sort_order: int = 0
    is_active: bool = True


class ReportIn(BaseModel):
    report_type: str = Field(min_length=1, max_length=16)
    summary: str = Field(default="", max_length=500)
    logs: str = Field(default="", max_length=20000)
    device_model: str = Field(default="", max_length=128)
    android_version: str = Field(default="", max_length=32)
    app_version: str = Field(default="", max_length=32)
    username: str = Field(default="", max_length=64)


class SettingsIn(BaseModel):
    guest_login_enabled: bool | None = None
    guest_enabled: bool | None = None
    guest_quota_gb: float | None = None
    guest_days: int | None = None
    purchase_url: str = ""
    support_url: str = ""
    support_whatsapp_url: str | None = None
    support_telegram_url: str | None = None
    support_instagram_url: str | None = None
    reseller_url: str | None = None


class AppUpdateOut(BaseModel):
    version_code: int
    version_name: str
    download_url: str
    changelog_fa: str = ""
    force: bool = False
