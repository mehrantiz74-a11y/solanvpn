"""Small in-memory sliding-window limiter for login and report endpoints."""

from __future__ import annotations

import time
from collections import defaultdict, deque

from fastapi import HTTPException, Request


class RateLimiter:
    def __init__(self) -> None:
        self._hits: dict[str, deque[float]] = defaultdict(deque)

    def allow(self, key: str, limit: int, window_seconds: float) -> bool:
        now = time.monotonic()
        bucket = self._hits[key]
        cutoff = now - window_seconds
        while bucket and bucket[0] <= cutoff:
            bucket.popleft()
        if len(bucket) >= limit:
            return False
        bucket.append(now)
        return True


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
