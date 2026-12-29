from __future__ import annotations

import json


def test_app_update_returns_default_when_file_missing(client, tmp_path, monkeypatch):
    monkeypatch.setenv("SOLAN_APP_RELEASE_FILE", str(tmp_path / "missing.json"))
    res = client.get("/api/app-update")
    assert res.status_code == 200
    body = res.json()
    assert body["version_code"] == 12
    assert body["version_name"] == "2.0.10"
    assert body["download_url"] == "https://solan.mehransrv.ir/download/SolanVPN-universal.apk"
    assert isinstance(body["changelog_fa"], str)
    assert body["force"] is False


def test_app_update_reads_release_file(client, tmp_path, monkeypatch):
    release = tmp_path / "app_release.json"
    release.write_text(
        json.dumps(
            {
                "version_code": 13,
                "version_name": "2.0.11",
                "download_url": "https://solan.mehransrv.ir/download/SolanVPN-v2.0.11-universal.apk",
                "changelog_fa": "بهبود سرعت",
                "force": True,
            }
        ),
        encoding="utf-8",
    )
    monkeypatch.setenv("SOLAN_APP_RELEASE_FILE", str(release))
    res = client.get("/api/app-update")
    assert res.status_code == 200
    assert res.json() == {
        "version_code": 13,
        "version_name": "2.0.11",
        "download_url": "https://solan.mehransrv.ir/download/SolanVPN-v2.0.11-universal.apk",
        "changelog_fa": "بهبود سرعت",
        "force": True,
    }


def test_app_update_ignores_invalid_json_or_non_https_url(client, tmp_path, monkeypatch):
    release = tmp_path / "bad.json"
    release.write_text(
        json.dumps(
            {
                "version_code": 14,
                "version_name": "2.0.12",
                "download_url": "http://insecure.example.com/a.apk",
            }
        ),
        encoding="utf-8",
    )
    monkeypatch.setenv("SOLAN_APP_RELEASE_FILE", str(release))
    res = client.get("/api/app-update")
    assert res.status_code == 200
    body = res.json()
    assert body["version_code"] == 14
    assert body["download_url"].startswith("https://solan.mehransrv.ir/")
