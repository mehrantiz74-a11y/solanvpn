"""Async SQLite engine and session dependency."""

from __future__ import annotations

from collections.abc import AsyncIterator
from pathlib import Path

from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.config import Settings
from app.models import Base


def make_engine(settings: Settings):
    path = Path(settings.db_path)
    if not path.is_absolute():
        path = Path.cwd() / path
    path.parent.mkdir(parents=True, exist_ok=True)
    engine = create_async_engine(
        f"sqlite+aiosqlite:///{path}",
        connect_args={"check_same_thread": False},
    )

    @event.listens_for(engine.sync_engine, "connect")
    def _sqlite_pragmas(dbapi_conn, _connection_record) -> None:
        cursor = dbapi_conn.cursor()
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.execute("PRAGMA journal_mode=WAL")
        cursor.execute("PRAGMA busy_timeout=5000")
        cursor.close()

    return engine


def make_session_factory(engine) -> async_sessionmaker[AsyncSession]:
    return async_sessionmaker(engine, expire_on_commit=False, class_=AsyncSession)


async def init_models(engine) -> None:
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
        await conn.run_sync(_ensure_columns)


def _columns(sync_conn, table: str) -> set[str]:
    rows = sync_conn.exec_driver_sql(f"PRAGMA table_info({table})").fetchall()
    return {row[1] for row in rows}


def _ensure_columns(sync_conn) -> None:
    names = _columns(sync_conn, "devices")
    if "push_token" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN push_token VARCHAR(512) DEFAULT ''")
    if "os_version" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN os_version VARCHAR(32) DEFAULT ''")
    if "app_version" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN app_version VARCHAR(32) DEFAULT ''")
    user_names = _columns(sync_conn, "users")
    if "traffic_reset_epoch" not in user_names:
        sync_conn.exec_driver_sql("ALTER TABLE users ADD COLUMN traffic_reset_epoch INTEGER DEFAULT 0")
    admin_names = _columns(sync_conn, "admins")
    if "token_version" not in admin_names:
        sync_conn.exec_driver_sql("ALTER TABLE admins ADD COLUMN token_version INTEGER DEFAULT 0")


async def begin_immediate(session: AsyncSession) -> None:
    """Take the SQLite writer lock before reading counters that must not race."""
    await session.commit()
    connection = await session.connection()
    await connection.exec_driver_sql("BEGIN IMMEDIATE")


async def session_dependency(request) -> AsyncIterator[AsyncSession]:
    factory: async_sessionmaker[AsyncSession] = request.app.state.sessions
    async with factory() as session:
        try:
            yield session
            await session.commit()
        except Exception:
            await session.rollback()
            raise
