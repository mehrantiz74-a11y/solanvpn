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
        cursor.close()

    return engine


def make_session_factory(engine) -> async_sessionmaker[AsyncSession]:
    return async_sessionmaker(engine, expire_on_commit=False, class_=AsyncSession)


async def init_models(engine) -> None:
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
        await conn.run_sync(_ensure_device_columns)


def _ensure_device_columns(sync_conn) -> None:
    rows = sync_conn.exec_driver_sql("PRAGMA table_info(devices)").fetchall()
    names = {row[1] for row in rows}
    if "push_token" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN push_token VARCHAR(512) DEFAULT ''")
    if "os_version" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN os_version VARCHAR(32) DEFAULT ''")
    if "app_version" not in names:
        sync_conn.exec_driver_sql("ALTER TABLE devices ADD COLUMN app_version VARCHAR(32) DEFAULT ''")


async def session_dependency(request) -> AsyncIterator[AsyncSession]:
    factory: async_sessionmaker[AsyncSession] = request.app.state.sessions
    async with factory() as session:
        try:
            yield session
            await session.commit()
        except Exception:
            await session.rollback()
            raise
