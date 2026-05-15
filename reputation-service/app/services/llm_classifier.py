from __future__ import annotations

import json
import logging
import re
from typing import Any

import httpx

from app.settings import Settings

logger = logging.getLogger(__name__)

DEEPSEEK_CHAT_URL = "https://api.deepseek.com/chat/completions"

SYSTEM_PROMPT = (
    "You are a chat moderation classifier. Evaluate ONLY the final user message. "
    "Use prior messages only to disambiguate tone. "
    "Respond with strict JSON only, no markdown, using this schema: "
    '{"toxicity_score":0.0,"intent":"neutral","confidence":0.0,"flags":[]}. '
    "intent must be one of: friendly, neutral, defensive, sarcastic, frustrated, "
    "aggressive, threatening, spam. "
    "flags may include: abuse, insult, threat, spam, or empty list."
)


class LLMClassifier:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings
        self._enabled = bool(
            settings.deepseek_enabled
            and settings.deepseek_api_key.strip()
        )
        self._model = settings.deepseek_model
        self._api_key = settings.deepseek_api_key.strip()

    @property
    def enabled(self) -> bool:
        return self._enabled

    def classify(self, message: str, context: list[str]) -> dict[str, Any] | None:
        if not self._enabled:
            return None

        recent = [m for m in context if m][-3:]
        context_block = "\n".join(f"- {line}" for line in recent) if recent else "(none)"
        user_prompt = (
            f"Prior messages:\n{context_block}\n\n"
            f"Final message to evaluate:\n{message}\n\n"
            "Return JSON only."
        )

        try:
            with httpx.Client(timeout=8.0) as client:
                response = client.post(
                    DEEPSEEK_CHAT_URL,
                    headers={
                        "Authorization": f"Bearer {self._api_key}",
                        "Content-Type": "application/json",
                    },
                    json={
                        "model": self._model,
                        "messages": [
                            {"role": "system", "content": SYSTEM_PROMPT},
                            {"role": "user", "content": user_prompt},
                        ],
                        "temperature": 0.0,
                        "max_tokens": 200,
                    },
                )
                response.raise_for_status()
                payload = response.json()
        except Exception as exc:
            logger.warning("[AI_LLM] DeepSeek request failed: %s", exc)
            return None

        try:
            content = payload["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError) as exc:
            logger.warning("[AI_LLM] Unexpected DeepSeek response shape: %s", exc)
            return None

        parsed = self._parse_json_content(content)
        if parsed is None:
            logger.warning("[AI_LLM] Failed to parse DeepSeek JSON from: %r", content[:200])
            return None

        result = self._normalize_result(parsed)
        logger.info(
            "[AI_LLM] DeepSeek used, score=%.2f intent=%s",
            result["toxicity_score"],
            result["intent"],
        )
        return result

    @staticmethod
    def _parse_json_content(content: str) -> dict[str, Any] | None:
        text = content.strip()
        if text.startswith("```"):
            text = re.sub(r"^```(?:json)?\s*", "", text)
            text = re.sub(r"\s*```$", "", text)
        try:
            data = json.loads(text)
        except json.JSONDecodeError:
            match = re.search(r"\{.*\}", text, re.DOTALL)
            if not match:
                return None
            try:
                data = json.loads(match.group(0))
            except json.JSONDecodeError:
                return None
        return data if isinstance(data, dict) else None

    @staticmethod
    def _normalize_result(data: dict[str, Any]) -> dict[str, Any]:
        toxicity = float(data.get("toxicity_score", 0.0))
        toxicity = max(0.0, min(1.0, toxicity))
        intent = str(data.get("intent", "neutral")).lower()
        confidence = float(data.get("confidence", 0.5))
        confidence = max(0.0, min(1.0, confidence))
        raw_flags = data.get("flags") or []
        flags = sorted({str(f).lower() for f in raw_flags if f})
        return {
            "toxicity_score": toxicity,
            "intent": intent,
            "confidence": confidence,
            "flags": flags,
        }
