"""In-process announcement fan-out for live SSE clients."""

from __future__ import annotations

import asyncio
from typing import Any


class AnnouncementHub:
    def __init__(self) -> None:
        self.queues: list[asyncio.Queue] = []
        self.latest: dict[str, Any] | None = None

    def subscribe(self) -> asyncio.Queue:
        queue: asyncio.Queue = asyncio.Queue(maxsize=16)
        self.queues.append(queue)
        return queue

    def unsubscribe(self, queue: asyncio.Queue) -> None:
        if queue in self.queues:
            self.queues.remove(queue)

    async def publish(self, item: dict[str, Any]) -> None:
        self.latest = item
        for queue in list(self.queues):
            if queue.full():
                try:
                    queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            queue.put_nowait(item)
