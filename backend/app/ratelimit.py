"""Small in-memory sliding-window limiter for login and report endpoints."""

from __future__ import annotations

import threading
import time
from collections import deque

from fastapi import HTTPException, Request


class RateLimiter:
    def __init__(self) -> None:
        self._hits: dict[str, deque[float]] = {}
        self._window = 0.0
        self._next_sweep = 0.0
        self._lock = threading.Lock()

    def _bucket(self, key: str, window_seconds: float) -> deque[float]:
        now = time.monotonic()
        self._window = max(self._window, window_seconds)
        if now >= self._next_sweep:
            # Drop keys whose newest hit has expired, so idle keys do not pile up.
            old = now - self._window
            for stale in [k for k, v in self._hits.items() if not v or v[-1] <= old]:
                del self._hits[stale]
            self._next_sweep = now + 60.0
        bucket = self._hits.setdefault(key, deque())
        cutoff = now - window_seconds
        while bucket and bucket[0] <= cutoff:
            bucket.popleft()
        return bucket

    def blocked(self, key: str, limit: int, window_seconds: float) -> bool:
        with self._lock:
            return len(self._bucket(key, window_seconds)) >= limit

    def record(self, key: str, window_seconds: float) -> None:
        with self._lock:
            self._bucket(key, window_seconds).append(time.monotonic())

    def allow(self, key: str, limit: int, window_seconds: float) -> bool:
        with self._lock:
            if len(self._bucket(key, window_seconds)) >= limit:
                return False
            self._bucket(key, window_seconds).append(time.monotonic())
            return True

    def reserve(self, limits: list[tuple[str, int]], window_seconds: float) -> bool:
        """Atomically check every key and record one hit on each, or record nothing."""
        with self._lock:
            for key, limit in limits:
                if len(self._bucket(key, window_seconds)) >= limit:
                    return False
            now = time.monotonic()
            for key, _limit in limits:
                self._bucket(key, window_seconds).append(now)
            return True

    def release(self, keys: list[str], window_seconds: float) -> None:
        """Drop one reserved hit from each key after a successful login."""
        with self._lock:
            for key in keys:
                bucket = self._bucket(key, window_seconds)
                if bucket:
                    bucket.pop()


def client_ip(request: Request) -> str:
    # Nginx overwrites X-Real-IP with the TCP peer. X-Forwarded-For is client-controlled.
    real_ip = (request.headers.get("x-real-ip") or "").strip()
    if real_ip and "," not in real_ip and " " not in real_ip:
        return real_ip
    if request.client and request.client.host:
        return request.client.host
    return "unknown"


def client_key(request: Request, scope: str) -> str:
    return f"{scope}:{client_ip(request)}"


def enforce_rate_limit(request: Request, scope: str, limit: int, window_seconds: float = 600.0) -> None:
    enforce_rate_limit_key(request, client_key(request, scope), limit, window_seconds)


def enforce_rate_limit_key(request: Request, key: str, limit: int, window_seconds: float = 600.0) -> None:
    limiter: RateLimiter = request.app.state.limiter
    if not limiter.allow(key, limit, window_seconds):
        raise HTTPException(status_code=429, detail="تعداد درخواست‌ها زیاد است؛ کمی بعد دوباره تلاش کنید")


def reject_if_limited(request: Request, key: str, limit: int, window_seconds: float = 600.0) -> None:
    limiter: RateLimiter = request.app.state.limiter
    if limiter.blocked(key, limit, window_seconds):
        raise HTTPException(status_code=429, detail="تعداد درخواست‌ها زیاد است؛ کمی بعد دوباره تلاش کنید")


def record_rate_limit_hit(request: Request, key: str, window_seconds: float = 600.0) -> None:
    limiter: RateLimiter = request.app.state.limiter
    limiter.record(key, window_seconds)


def reserve_login_attempt(request: Request, keys: list[tuple[str, int]], window_seconds: float = 600.0) -> None:
    limiter: RateLimiter = request.app.state.limiter
    if not limiter.reserve(keys, window_seconds):
        raise HTTPException(status_code=429, detail="تعداد درخواست‌ها زیاد است؛ کمی بعد دوباره تلاش کنید")


def release_login_attempt(request: Request, keys: list[str], window_seconds: float = 600.0) -> None:
    limiter: RateLimiter = request.app.state.limiter
    limiter.release(keys, window_seconds)
