"""Public app update metadata endpoint."""

from __future__ import annotations

import json
import os
from pathlib import Path

from fastapi import APIRouter

from app.apk_info import apk_info
from app.schemas import AppUpdateOut

router = APIRouter()

DEFAULT_RELEASE_FILE = "/opt/solanvpn/backend/data/app_release.json"
DEFAULT_APP_RELEASE = {
    "version_code": 15,
    "version_name": "2.0.13",
    "download_url": "https://solan.mehransrv.ir/download/SolanVPN-universal.apk",
    "changelog_fa": "رفع مشکل اتصال در گوشی‌های شیائومی، اتصال خودکار به سرور با کمترین پینگ، دکمهٔ اتصال سریع‌تر، ماندن نتیجهٔ تست پینگ تا بستن برنامه، نمایش تعداد اعلان‌های خوانده‌نشده و بهبود پایداری",
    "force": False,
}


def _load_release() -> AppUpdateOut:
    path = Path(os.environ.get("SOLAN_APP_RELEASE_FILE", DEFAULT_RELEASE_FILE))
    data = dict(DEFAULT_APP_RELEASE)
    apk = apk_info()
    if apk["available"]:
        data["download_url"] = apk["url"]
        code = apk["version_code"]
        if code.isdigit() and int(code) > 0 and apk["version_name"]:
            if int(code) != data["version_code"]:
                data["changelog_fa"] = ""
            data["version_code"] = int(code)
            data["version_name"] = apk["version_name"]
    if path.is_file():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                if isinstance(loaded.get("version_code"), int) and loaded["version_code"] > 0:
                    data["version_code"] = loaded["version_code"]
                if isinstance(loaded.get("version_name"), str) and loaded["version_name"].strip():
                    data["version_name"] = loaded["version_name"].strip()
                if isinstance(loaded.get("download_url"), str) and loaded["download_url"].strip().startswith("https://"):
                    data["download_url"] = loaded["download_url"].strip()
                if isinstance(loaded.get("changelog_fa"), str):
                    data["changelog_fa"] = loaded["changelog_fa"].strip()
                if isinstance(loaded.get("force"), bool):
                    data["force"] = loaded["force"]
        except (OSError, ValueError, TypeError):
            pass
    return AppUpdateOut(**data)


@router.get("/api/app-update", response_model=AppUpdateOut)
async def app_update() -> AppUpdateOut:
    return _load_release()
