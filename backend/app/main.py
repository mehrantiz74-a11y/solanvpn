"""SolanVPN FastAPI application."""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, Request
from fastapi.responses import FileResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from fastapi.templating import Jinja2Templates
from starlette.exceptions import HTTPException as StarletteHTTPException
from starlette.responses import JSONResponse

from app.config import Settings
from app.database import init_models, make_engine, make_session_factory
from app.routers.access import router as access_router
from app.notify import AnnouncementHub
from app.apk_info import apk_info
from app.ratelimit import RateLimiter
from app.routers.admin import router as admin_router
from app.routers.mobile import router as mobile_router
from app.routers.update import router as update_router
from app.seed import seed

log = logging.getLogger("solanvpn")
ROOT = Path(__file__).resolve().parent
TEMPLATES = Jinja2Templates(directory=str(ROOT / "templates"))


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        engine = make_engine(settings)
        sessions = make_session_factory(engine)
        app.state.engine = engine
        app.state.sessions = sessions
        await init_models(engine)
        await seed(sessions, settings)
        yield
        await engine.dispose()

    app = FastAPI(title=settings.brand_name, version=settings.api_version, lifespan=lifespan)
    app.state.settings = settings
    app.state.hub = AnnouncementHub()
    app.state.limiter = RateLimiter()

    @app.middleware("http")
    async def security_headers(request: Request, call_next):
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["X-Permitted-Cross-Domain-Policies"] = "none"
        return response
    app.include_router(mobile_router)
    app.include_router(update_router)
    app.include_router(access_router)
    app.include_router(admin_router)
    app.mount("/static", StaticFiles(directory=str(ROOT / "static")), name="static")

    @app.exception_handler(Exception)
    async def unhandled(request: Request, exc: Exception):
        if isinstance(exc, StarletteHTTPException):
            detail = exc.detail if isinstance(exc.detail, str) else "خطا"
            return JSONResponse(status_code=exc.status_code, content={"detail": detail})
        log.exception("unhandled error on %s", request.url.path)
        return JSONResponse(status_code=500, content={"detail": "خطای داخلی سرور"})

    @app.get("/")
    async def root():
        return RedirectResponse("/admin")

    @app.get("/favicon.ico")
    async def favicon():
        return FileResponse(ROOT / "static" / "logo.png")

    @app.get("/admin")
    async def admin_page(request: Request):
        return TEMPLATES.TemplateResponse(
            request=request,
            name="admin.html",
            context={"brand": settings.brand_name, "version": settings.api_version, "apk": apk_info()},
            headers={"Cache-Control": "no-store"},
        )

    return app


app = create_app()
