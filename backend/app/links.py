"""Normalize support links pasted into the admin panel."""

from __future__ import annotations


def normalize_support_url(raw: str, kind: str) -> str:
    text = (raw or "").strip()
    if not text:
        return ""
    lowered = text.lower()
    if lowered.startswith("http://") or lowered.startswith("https://"):
        return text
    if text.startswith("@"):
        text = text[1:].strip()
    hostish = text.lstrip("/")
    prefixes = ("t.me/", "telegram.me/", "wa.me/", "api.whatsapp.com/", "instagram.com/", "www.instagram.com/", "www.t.me/")
    if any(hostish.lower().startswith(prefix) for prefix in prefixes):
        return "https://" + hostish
    if kind == "whatsapp":
        digits = "".join(ch for ch in text if ch.isdigit())
        if digits and digits == text.replace("+", "").replace(" ", "").replace("-", ""):
            return "https://wa.me/" + digits
        return "https://wa.me/" + text.lstrip("/")
    if kind == "telegram":
        return "https://t.me/" + text.lstrip("/")
    if kind == "instagram":
        return "https://instagram.com/" + text.lstrip("/")
    return "https://" + hostish
