"""Subscription keys, referral codes and 8-digit device link codes."""

from __future__ import annotations

import secrets

_KEY = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"


def _block(size: int = 4) -> str:
    return "".join(secrets.choice(_KEY) for _ in range(size))


def new_subscription_key() -> str:
    return f"SLN-{_block()}-{_block()}-{_block()}"


def new_referral_code() -> str:
    letters = "".join(secrets.choice(_LETTERS) for _ in range(2))
    digits = f"{secrets.randbelow(100000):05d}"
    return f"{letters}{digits}"


def new_link_code() -> str:
    return f"{secrets.randbelow(100_000_000):08d}"
