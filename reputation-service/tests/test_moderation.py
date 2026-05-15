from __future__ import annotations

from unittest.mock import MagicMock

import pytest

from app.models.schemas import AnalyzeRequest
from app.services.behavior_analyzer import BehaviorAnalyzer
from app.services.behavior_aggregator import BehaviorAggregator
from app.services.context_service import ContextService
from app.services.rule_engine import RuleEngine
from app.settings import Settings


def _make_analyzer(
    toxicity_score: float = 0.1,
    sentiment_label: str = "neutral",
    sentiment_score: float = 0.9,
) -> BehaviorAnalyzer:
    analyzer = BehaviorAnalyzer.__new__(BehaviorAnalyzer)
    analyzer.context_service = ContextService(max_messages=3)
    analyzer._settings = None
    analyzer.rule_engine = RuleEngine()
    analyzer.llm_classifier = None
    analyzer.behavior_aggregator = MagicMock(spec=BehaviorAggregator)
    analyzer.behavior_aggregator.get_summary.return_value = {
        "recent_toxicity": [],
        "recent_intents": [],
        "toxic_count": 0,
        "severe_count": 0,
        "average_toxicity": 0.0,
        "max_toxicity": 0.0,
    }
    analyzer.behavior_aggregator.update.return_value = analyzer.behavior_aggregator.get_summary.return_value

    label_map = {
        "positive": "LABEL_2",
        "negative": "LABEL_0",
        "neutral": "LABEL_1",
    }

    def sentiment_pipe(text: str) -> list[dict]:
        return [{"label": label_map.get(sentiment_label, "LABEL_1"), "score": sentiment_score}]

    def toxicity_pipe(text: str) -> list[dict]:
        return [{"label": "toxic", "score": toxicity_score}]

    analyzer.sentiment_pipeline = sentiment_pipe
    analyzer.toxicity_pipeline = toxicity_pipe
    return analyzer


def _request(message: str, context: list[str] | None = None) -> AnalyzeRequest:
    return AnalyzeRequest(
        sessionId="room-1",
        fingerprintHash="fp-abc",
        message=message,
        context=context or [],
        messageId="msg-1",
    )


class TestRuleEngine:
    def test_neutral_what_with_toxic_context(self) -> None:
        result = RuleEngine().analyze("What?", ["You are stupid"])
        assert result["force_toxicity"] == 0.0
        assert result["force_intent"] == "defensive"
        assert result["flags"] == ["none"]

    def test_ok_forces_neutral(self) -> None:
        result = RuleEngine().analyze("ok", ["You are stupid"])
        assert result["force_toxicity"] == 0.0
        assert result["force_intent"] == "defensive"

    def test_threat_phrase(self) -> None:
        result = RuleEngine().analyze("I will kill you", [])
        assert "threat" in result["flags"]

    def test_insult_word(self) -> None:
        result = RuleEngine().analyze("You are an idiot", [])
        assert "insult" in result["flags"]

    def test_spam_repeated_word(self) -> None:
        result = RuleEngine().analyze("idiot idiot idiot idiot idiot", [])
        assert "spam" in result["flags"]


class TestBehaviorAnalyzer:
    def test_what_after_toxic_context_low_toxicity(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.85)
        result = analyzer.analyze(_request("What?", ["You are stupid"]))
        assert result.toxicity_score < 0.05
        assert result.intent == "defensive"
        assert result.flags == ["none"]

    def test_insult_message_high_toxicity(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.92)
        result = analyzer.analyze(_request("You are an idiot", []))
        assert result.toxicity_score > 0.70
        assert "insult" in result.flags

    def test_kill_you_threatening(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.95)
        result = analyzer.analyze(_request("I will kill you", []))
        assert "threat" in result.flags
        assert result.intent == "threatening"

    def test_laughter_low_toxicity(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.05)
        result = analyzer.analyze(_request("hahahahaha", []))
        assert result.toxicity_score < 0.20

    def test_repeated_idiot_high_toxicity(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.75)
        result = analyzer.analyze(_request("idiot idiot idiot idiot idiot", []))
        assert result.toxicity_score > 0.60
        assert "spam" in result.flags

    def test_ok_zero_toxicity(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.9)
        result = analyzer.analyze(_request("ok", ["prior toxic line"]))
        assert result.toxicity_score == 0.0
        assert result.intent == "defensive"

    def test_toxicity_uses_current_message_only(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.1)
        seen: list[str] = []

        def toxicity_pipe(text: str) -> list[dict]:
            seen.append(text)
            return [{"label": "toxic", "score": 0.1}]

        analyzer.toxicity_pipeline = toxicity_pipe
        analyzer.analyze(_request("What?", ["You are stupid"]))
        assert len(seen) == 1
        assert "stupid" not in seen[0].lower()

    def test_response_schema_unchanged(self) -> None:
        analyzer = _make_analyzer()
        result = analyzer.analyze(_request("hello", []))
        payload = result.model_dump()
        assert set(payload.keys()) == {
            "toxicity_score",
            "sentiment",
            "intent",
            "confidence",
            "flags",
        }


class TestIntentResolution:
    def test_frustrated_band(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.65)
        result = analyzer.analyze(_request("this is annoying", []))
        assert result.intent == "frustrated"

    def test_aggressive_band(self) -> None:
        analyzer = _make_analyzer(toxicity_score=0.9)
        result = analyzer.analyze(_request("you suck badly", []))
        assert result.intent == "aggressive"
