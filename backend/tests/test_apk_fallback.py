from __future__ import annotations

import shutil
from pathlib import Path

from app import apk_info as apk_module

LIVE_UNIVERSAL = Path("/var/www/solanvpn-dl/SolanVPN-universal.apk")


def _reset_cache():
    apk_module._cache["key"] = None
    apk_module._cache["info"] = None


def test_apk_info_falls_back_to_arm64_when_universal_missing(tmp_path, monkeypatch):
    if not LIVE_UNIVERSAL.is_file():
        return
    shutil.copy2(LIVE_UNIVERSAL, tmp_path / "SolanVPN-arm64.apk")
    monkeypatch.setattr(apk_module, "APK_PATH", tmp_path / "SolanVPN-universal.apk")
    _reset_cache()
    try:
        info = apk_module.apk_info()
    finally:
        _reset_cache()
    assert info["available"] is True
    assert info["url"].endswith("/SolanVPN-arm64.apk")
    assert info["version_name"]


def test_apk_info_prefers_universal(tmp_path, monkeypatch):
    if not LIVE_UNIVERSAL.is_file():
        return
    shutil.copy2(LIVE_UNIVERSAL, tmp_path / "SolanVPN-universal.apk")
    shutil.copy2(LIVE_UNIVERSAL, tmp_path / "SolanVPN-arm64.apk")
    monkeypatch.setattr(apk_module, "APK_PATH", tmp_path / "SolanVPN-universal.apk")
    _reset_cache()
    try:
        info = apk_module.apk_info()
    finally:
        _reset_cache()
    assert info["url"].endswith("/SolanVPN-universal.apk")


def test_apk_info_unavailable_when_neither_exists(tmp_path, monkeypatch):
    monkeypatch.setattr(apk_module, "APK_PATH", tmp_path / "SolanVPN-universal.apk")
    _reset_cache()
    try:
        info = apk_module.apk_info()
    finally:
        _reset_cache()
    assert info["available"] is False
