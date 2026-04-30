from __future__ import annotations

import json

import redis

from app.models.schemas import AnalyzeResponse
from app.settings import Settings


class CacheService:
    def __init__(self, settings: Settings) -> None:
        self.enabled = settings.redis_enabled
        self.ttl_seconds = settings.ai_result_ttl_seconds
        self._client: redis.Redis | None = None

        if self.enabled:
            self._client = redis.Redis(
                host=settings.redis_host,
                port=settings.redis_port,
                db=settings.redis_db,
                socket_timeout=1,
                socket_connect_timeout=1,
                decode_responses=True,
            )

    def store_ai_result(self, session_id: str, message_id: str, result: AnalyzeResponse) -> None:
        if not self._client:
            return
        key = f"ai:{session_id}:{message_id}"
        value = {
            "toxicity_score": result.toxicity_score,
            "intent": result.intent,
        }
        self._client.setex(key, self.ttl_seconds, json.dumps(value))
