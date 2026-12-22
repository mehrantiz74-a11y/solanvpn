"""Runtime settings. The visible brand name lives here once."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path


BRAND_NAME = "SolanVPN"
API_VERSION = "1.0.0"


def _flag(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None:
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    db_path: str
    secret_key: str
    admin_username: str
    admin_password: str
    seed_demo: bool
    bcrypt_rounds: int
    brand_name: str = BRAND_NAME
    api_version: str = API_VERSION

    @staticmethod
    def from_env() -> "Settings":
        here = Path(__file__).resolve().parent.parent
        db = os.environ.get("SOLAN_DB_PATH", str(here / "data" / "solanvpn.db"))
        secret_key = (
            os.environ.get("JWT_SECRET")
            or os.environ.get("SOLAN_JWT_SECRET")
            or os.environ.get("SOLAN_SECRET_KEY")
            or ""
        ).strip()
        if not secret_key:
            raise RuntimeError("JWT_SECRET, SOLAN_JWT_SECRET, or SOLAN_SECRET_KEY must be set")
        admin_username = (os.environ.get("SOLAN_ADMIN_USERNAME") or "Mehran").strip() or "Mehran"
        return Settings(
            db_path=db,
            secret_key=secret_key,
            admin_username=admin_username,
            admin_password=os.environ.get("SOLAN_ADMIN_PASSWORD", ""),
            seed_demo=_flag("SOLAN_SEED_DEMO", False),
            bcrypt_rounds=int(os.environ.get("SOLAN_BCRYPT_ROUNDS", "12")),
        )
