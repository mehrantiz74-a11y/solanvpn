"""Hot SQLite backup and validated restore for the admin panel."""

from __future__ import annotations

import asyncio
import json
import os
import shutil
import sqlite3
import tempfile
import zipfile
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from fastapi import HTTPException, Request, UploadFile

from app.config import API_VERSION, Settings
from app.database import init_models, make_engine, make_session_factory
from app.models import Base

MAX_UPLOAD_BYTES = 50 * 1024 * 1024
MAX_DB_BYTES = 100 * 1024 * 1024
MAX_META_BYTES = 64 * 1024
ALLOWED_MEMBERS = {"solanvpn.db", "backup_meta.json"}
REQUIRED_TABLES = frozenset(mapper.local_table.name for mapper in Base.registry.mappers)
ENV_SECRET_KEYS = ("SOLAN_JWT_SECRET", "JWT_SECRET", "SOLAN_SECRET_KEY")


def utc_stamp(now: datetime | None = None) -> str:
    moment = now or datetime.now(timezone.utc)
    return moment.strftime("%Y%m%d-%H%M%S")


def resolve_db_path(settings: Settings) -> Path:
    path = Path(settings.db_path)
    if not path.is_absolute():
        path = Path.cwd() / path
    return path


def restore_lock(request: Request) -> asyncio.Lock:
    lock = getattr(request.app.state, "backup_lock", None)
    if lock is None:
        lock = asyncio.Lock()
        request.app.state.backup_lock = lock
    return lock


def hot_backup(source: Path, destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        destination.unlink()
    src = sqlite3.connect(str(source), timeout=30)
    try:
        src.execute("PRAGMA busy_timeout=5000")
        dst = sqlite3.connect(str(destination))
        try:
            src.backup(dst)
            dst.commit()
        finally:
            dst.close()
    finally:
        src.close()


def _count(conn: sqlite3.Connection, table: str) -> int:
    row = conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()
    return int(row[0] if row else 0)


def inspect_database(path: Path) -> dict[str, int]:
    if not path.is_file():
        raise HTTPException(status_code=400, detail="فایل پایگاه داده در بکاپ پیدا نشد")
    if path.stat().st_size > MAX_DB_BYTES:
        raise HTTPException(status_code=400, detail="حجم پایگاه داده بکاپ بیش از حد مجاز است")
    try:
        conn = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    except sqlite3.Error as exc:
        raise HTTPException(status_code=400, detail="فایل پایگاه داده بکاپ خوانده نشد") from exc
    try:
        try:
            check = conn.execute("PRAGMA integrity_check").fetchone()
        except sqlite3.Error as exc:
            raise HTTPException(status_code=400, detail="پایگاه داده بکاپ سالم نیست") from exc
        if not check or str(check[0]).lower() != "ok":
            raise HTTPException(status_code=400, detail="پایگاه داده بکاپ سالم نیست")
        names = {
            row[0]
            for row in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()
        }
        missing = sorted(REQUIRED_TABLES - names)
        if missing:
            raise HTTPException(status_code=400, detail="جدول‌های لازم صولان وی‌پی‌ان در بکاپ نیست")
        return {
            "users": _count(conn, "users"),
            "servers": _count(conn, "servers"),
            "admins": _count(conn, "admins"),
        }
    finally:
        conn.close()


def build_backup_archive(settings: Settings) -> tuple[Path, str]:
    stamp = utc_stamp()
    filename = f"solanvpn-backup-{stamp}.zip"
    work = Path(tempfile.mkdtemp(prefix="solanvpn-backup-"))
    db_copy = work / "solanvpn.db"
    hot_backup(resolve_db_path(settings), db_copy)
    counts = inspect_database(db_copy)
    meta = {
        "format_version": 1,
        "app_version": API_VERSION,
        "created_at": datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "jwt_secret": settings.secret_key,
        "users": counts["users"],
        "servers": counts["servers"],
        "admins": counts["admins"],
    }
    (work / "backup_meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    archive = work / filename
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as zipped:
        zipped.write(db_copy, "solanvpn.db")
        zipped.write(work / "backup_meta.json", "backup_meta.json")
    return archive, filename


def _safe_member_name(name: str) -> str:
    cleaned = name.replace("\\", "/")
    if cleaned.startswith("/") or cleaned.startswith("../") or "/../" in f"/{cleaned}/" or cleaned in {".", ".."}:
        raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
    if cleaned != Path(cleaned).name or cleaned not in ALLOWED_MEMBERS:
        raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
    return cleaned


def _read_meta(path: Path) -> dict:
    if not path.exists():
        return {}
    if path.stat().st_size > MAX_META_BYTES:
        raise HTTPException(status_code=400, detail="فایل مشخصات بکاپ نامعتبر است")
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        raise HTTPException(status_code=400, detail="فایل مشخصات بکاپ نامعتبر است") from exc
    if not isinstance(payload, dict):
        raise HTTPException(status_code=400, detail="فایل مشخصات بکاپ نامعتبر است")
    version = payload.get("format_version", 1)
    if version != 1:
        raise HTTPException(status_code=400, detail="نسخه فایل بکاپ پشتیبانی نمی‌شود")
    secret = payload.get("jwt_secret", "")
    if secret is None:
        secret = ""
    if not isinstance(secret, str) or "\n" in secret or "\r" in secret or "\x00" in secret:
        raise HTTPException(status_code=400, detail="کلید نشست داخل بکاپ نامعتبر است")
    payload["jwt_secret"] = secret.strip()
    return payload


async def save_upload(upload: UploadFile, destination: Path) -> None:
    size = 0
    destination.parent.mkdir(parents=True, exist_ok=True)
    with destination.open("wb") as handle:
        while True:
            chunk = await upload.read(1024 * 1024)
            if not chunk:
                break
            size += len(chunk)
            if size > MAX_UPLOAD_BYTES:
                raise HTTPException(status_code=413, detail="حجم فایل بکاپ بیشتر از ۵۰ مگابایت است")
            handle.write(chunk)
    if size < 4:
        raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
    with destination.open("rb") as handle:
        magic = handle.read(4)
    if magic[:2] != b"PK":
        raise HTTPException(status_code=400, detail="فقط فایل زیپ بکاپ پذیرفته می‌شود")


def extract_backup(archive: Path, destination: Path) -> tuple[Path, dict]:
    try:
        zipped = zipfile.ZipFile(archive)
    except zipfile.BadZipFile as exc:
        raise HTTPException(status_code=400, detail="فقط فایل زیپ بکاپ پذیرفته می‌شود") from exc
    with zipped:
        names: list[str] = []
        for info in zipped.infolist():
            if info.is_dir():
                raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
            if info.flag_bits & 0x1:
                raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
            name = _safe_member_name(info.filename)
            if name in names:
                raise HTTPException(status_code=400, detail="فایل بکاپ نامعتبر است")
            names.append(name)
            if name == "solanvpn.db" and info.file_size > MAX_DB_BYTES:
                raise HTTPException(status_code=400, detail="حجم پایگاه داده بکاپ بیش از حد مجاز است")
            if name == "backup_meta.json" and info.file_size > MAX_META_BYTES:
                raise HTTPException(status_code=400, detail="فایل مشخصات بکاپ نامعتبر است")
        if "solanvpn.db" not in names:
            raise HTTPException(status_code=400, detail="فایل solanvpn.db داخل بکاپ نیست")
        for name in names:
            target = destination / name
            with zipped.open(name) as source, target.open("wb") as handle:
                written = 0
                limit = MAX_DB_BYTES if name == "solanvpn.db" else MAX_META_BYTES
                while True:
                    chunk = source.read(1024 * 1024)
                    if not chunk:
                        break
                    written += len(chunk)
                    if written > limit:
                        raise HTTPException(status_code=400, detail="حجم فایل داخل بکاپ بیش از حد مجاز است")
                    handle.write(chunk)
    meta = _read_meta(destination / "backup_meta.json")
    inspect_database(destination / "solanvpn.db")
    return destination / "solanvpn.db", meta


def env_file_path() -> Path | None:
    configured = (os.environ.get("SOLAN_ENV_FILE") or "").strip()
    if configured:
        path = Path(configured)
        return path if path.is_file() else None
    path = Path.cwd() / ".env"
    return path if path.is_file() else None


def update_env_secret(secret: str) -> bool:
    path = env_file_path()
    if path is None:
        return False
    original = path.read_text(encoding="utf-8")
    lines = original.splitlines()
    seen: set[str] = set()
    updated: list[str] = []
    for line in lines:
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in line:
            updated.append(line)
            continue
        key = line.split("=", 1)[0].strip()
        if key in ENV_SECRET_KEYS:
            updated.append(f"{key}={secret}")
            seen.add(key)
        else:
            updated.append(line)
    if "SOLAN_JWT_SECRET" not in seen:
        updated.append(f"SOLAN_JWT_SECRET={secret}")
    text = "\n".join(updated) + "\n"
    fd, tmp_name = tempfile.mkstemp(prefix=".env.", dir=str(path.parent))
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(text)
            handle.flush()
            os.fsync(handle.fileno())
        os.chmod(tmp_path, 0o600)
        os.replace(tmp_path, path)
        os.chmod(path, 0o600)
    except Exception:
        if tmp_path.exists():
            tmp_path.unlink()
        raise
    return True


def apply_runtime_secret(request: Request, secret: str) -> None:
    settings: Settings = request.app.state.settings
    request.app.state.settings = replace(settings, secret_key=secret)
    os.environ["SOLAN_JWT_SECRET"] = secret
    os.environ["JWT_SECRET"] = secret
    os.environ["SOLAN_SECRET_KEY"] = secret


def _sidecar_paths(db_path: Path) -> list[Path]:
    return [Path(str(db_path) + suffix) for suffix in ("-wal", "-shm", "-journal")]


async def reopen_database(request: Request) -> None:
    settings: Settings = request.app.state.settings
    engine = make_engine(settings)
    request.app.state.engine = engine
    request.app.state.sessions = make_session_factory(engine)
    await init_models(engine)


async def restore_database(request: Request, restored_db: Path) -> dict[str, int]:
    settings: Settings = request.app.state.settings
    db_path = resolve_db_path(settings)
    db_path.parent.mkdir(parents=True, exist_ok=True)
    stamp = utc_stamp()
    safety = db_path.with_name(f"{db_path.name}.pre-restore-{stamp}.bak")
    if db_path.exists():
        hot_backup(db_path, safety)
    engine = request.app.state.engine
    await engine.dispose()
    for sidecar in _sidecar_paths(db_path):
        if sidecar.exists():
            sidecar.unlink()
    staging = db_path.with_name(f"{db_path.name}.restore-tmp")
    try:
        shutil.copy2(restored_db, staging)
        os.replace(staging, db_path)
        for sidecar in _sidecar_paths(db_path):
            if sidecar.exists():
                sidecar.unlink()
        counts = inspect_database(db_path)
        await reopen_database(request)
        return counts
    except Exception:
        if staging.exists():
            staging.unlink()
        if safety.exists():
            shutil.copy2(safety, db_path)
            for sidecar in _sidecar_paths(db_path):
                if sidecar.exists():
                    sidecar.unlink()
        await reopen_database(request)
        raise
