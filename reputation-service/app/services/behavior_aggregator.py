from __future__ import annotations

import json
import logging
from typing import Any

import redis

from app.settings import Settings

logger = logging.getLogger(__name__)

MAX_HISTORY = 10


class BehaviorAggregator:
    def __init__(self, settings: Settings) -> None:
        self._enabled = settings.redis_enabled
        self._ttl_seconds = settings.behavior_history_ttl_seconds
        self._client: redis.Redis | None = None
        if self._enabled:
            self._client = redis.Redis(
                host=settings.redis_host,
                port=settings.redis_port,
                db=settings.redis_db,
                socket_timeout=1,
                socket_connect_timeout=1,
                decode_responses=True,
            )

    def _key(self, session_id: str, fingerprint_hash: str) -> str:
        return f"behavior:{session_id}:{fingerprint_hash}"

    def update(
        self,
        session_id: str,
        fingerprint_hash: str,
        toxicity_score: float,
        intent: str,
    ) -> dict[str, Any]:
        summary = self._empty_summary()
        if not self._client or not session_id or not fingerprint_hash:
            return summary

        key = self._key(session_id, fingerprint_hash)
        try:
            raw = self._client.get(key)
            state = json.loads(raw) if raw else self._empty_state()
        except (json.JSONDecodeError, redis.RedisError) as exc:
            logger.warning("[AI_AGGREGATE] Redis read failed: %s", exc)
            state = self._empty_state()

        scores: list[float] = state.get("recent_toxicity", [])
        intents: list[str] = state.get("recent_intents", [])
        scores.append(round(toxicity_score, 4))
        intents.append(intent)
        scores = scores[-MAX_HISTORY:]
        intents = intents[-MAX_HISTORY:]

        toxic_count = int(state.get("toxic_count", 0))
        severe_count = int(state.get("severe_count", 0))
        if toxicity_score > 0.5:
            toxic_count += 1
        if toxicity_score > 0.85:
            severe_count += 1

        average_toxicity = sum(scores) / len(scores) if scores else 0.0
        max_toxicity = max(scores) if scores else 0.0

        state = {
            "recent_toxicity": scores,
            "recent_intents": intents,
            "toxic_count": toxic_count,
            "severe_count": severe_count,
            "average_toxicity": round(average_toxicity, 4),
            "max_toxicity": round(max_toxicity, 4),
        }

        try:
            self._client.setex(key, self._ttl_seconds, json.dumps(state))
        except redis.RedisError as exc:
            logger.warning("[AI_AGGREGATE] Redis write failed: %s", exc)

        summary = {
            "recent_toxicity": scores,
            "recent_intents": intents,
            "toxic_count": toxic_count,
            "severe_count": severe_count,
            "average_toxicity": state["average_toxicity"],
            "max_toxicity": state["max_toxicity"],
        }
        logger.info(
            "[AI_AGGREGATE] historical_avg=%.2f max=%.2f toxic_count=%d",
            summary["average_toxicity"],
            summary["max_toxicity"],
            summary["toxic_count"],
        )
        return summary

    def get_summary(self, session_id: str, fingerprint_hash: str) -> dict[str, Any]:
        if not self._client or not session_id or not fingerprint_hash:
            return self._empty_summary()
        key = self._key(session_id, fingerprint_hash)
        try:
            raw = self._client.get(key)
            if not raw:
                return self._empty_summary()
            state = json.loads(raw)
        except (json.JSONDecodeError, redis.RedisError) as exc:
            logger.warning("[AI_AGGREGATE] Redis read failed: %s", exc)
            return self._empty_summary()
        return {
            "recent_toxicity": state.get("recent_toxicity", []),
            "recent_intents": state.get("recent_intents", []),
            "toxic_count": int(state.get("toxic_count", 0)),
            "severe_count": int(state.get("severe_count", 0)),
            "average_toxicity": float(state.get("average_toxicity", 0.0)),
            "max_toxicity": float(state.get("max_toxicity", 0.0)),
        }

    @staticmethod
    def _empty_state() -> dict[str, Any]:
        return {
            "recent_toxicity": [],
            "recent_intents": [],
            "toxic_count": 0,
            "severe_count": 0,
            "average_toxicity": 0.0,
            "max_toxicity": 0.0,
        }

    @staticmethod
    def _empty_summary() -> dict[str, Any]:
        return BehaviorAggregator._empty_state()
