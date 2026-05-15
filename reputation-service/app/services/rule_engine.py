from __future__ import annotations

import logging
import re
from typing import Any

logger = logging.getLogger(__name__)

NEUTRAL_SHORT_REPLIES = frozenset(
    {
        "what",
        "what?",
        "why",
        "why?",
        "okay",
        "ok",
        "huh",
        "huh?",
        "really",
        "really?",
        "sure",
        "lol",
        "lol?",
        "bro?",
        "who?",
        "how?",
        "wait",
        "wait?",
    }
)

THREAT_PHRASES = (
    "kill you",
    "hurt you",
    "find you",
    "die",
    "i will destroy you",
)

INSULT_WORDS = frozenset({"idiot", "stupid", "moron", "loser", "trash", "dumb"})

CONTEXT_TOXIC_HINTS = INSULT_WORDS | {"kill", "hate", "destroy", "hurt"}


def _normalize_token(text: str) -> str:
    return " ".join(text.lower().split()).strip()


class RuleEngine:
    def analyze(self, message: str, context: list[str]) -> dict[str, Any]:
        normalized = _normalize_token(message)
        flags: list[str] = []
        force_toxicity: float | None = None
        force_intent: str | None = None
        confidence_boost = 0.0
        reason = ""
        ambiguous = False

        if not normalized:
            return self._result(force_toxicity, force_intent, flags, confidence_boost, reason, ambiguous)

        token = normalized

        if token in NEUTRAL_SHORT_REPLIES:
            force_toxicity = 0.0
            force_intent = "defensive"
            flags = ["none"]
            reason = f"neutral_short_reply:{token!r}"
            logger.info("[AI_RULE] Neutral short reply detected: %r", message)
            return self._result(force_toxicity, force_intent, flags, 0.15, reason, ambiguous)

        lowered = normalized
        for phrase in THREAT_PHRASES:
            if phrase in lowered:
                if "threat" not in flags:
                    flags.append("threat")
                reason = reason or f"threat_phrase:{phrase}"

        for word in INSULT_WORDS:
            if re.search(rf"\b{re.escape(word)}\b", lowered):
                if "insult" not in flags:
                    flags.append("insult")
                reason = reason or f"insult_word:{word}"

        if self._is_spam(normalized):
            if "spam" not in flags:
                flags.append("spam")
            reason = reason or "spam_pattern"

        if self._is_ambiguous(normalized, context):
            ambiguous = True
            reason = reason or "ambiguous_context"

        if flags:
            flags = sorted(set(flags))
            logger.info("[AI_RULE] Rule flags=%s reason=%s", flags, reason)

        return self._result(force_toxicity, force_intent, flags, confidence_boost, reason, ambiguous)

    @staticmethod
    def _is_spam(text: str) -> bool:
        if len(text) > 2000:
            return True
        if re.search(r"(.)\1{8,}", text):
            return True
        words = text.split()
        if words:
            from collections import Counter

            counts = Counter(words)
            if any(count >= 5 for count in counts.values()):
                return True
        return False

    @staticmethod
    def _is_ambiguous(message: str, context: list[str]) -> bool:
        if message in NEUTRAL_SHORT_REPLIES:
            return False
        if len(message) > 50:
            return False
        context_blob = " ".join(context).lower()
        if not context_blob.strip():
            return False
        return any(hint in context_blob for hint in CONTEXT_TOXIC_HINTS)

    @staticmethod
    def _result(
        force_toxicity: float | None,
        force_intent: str | None,
        flags: list[str],
        confidence_boost: float,
        reason: str,
        ambiguous: bool,
    ) -> dict[str, Any]:
        return {
            "force_toxicity": force_toxicity,
            "force_intent": force_intent,
            "flags": flags,
            "confidence_boost": confidence_boost,
            "reason": reason,
            "ambiguous": ambiguous,
        }
