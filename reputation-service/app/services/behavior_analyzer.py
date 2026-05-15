from __future__ import annotations

import hashlib
import logging
from typing import Any

import torch
from transformers import pipeline

from app.models.schemas import AnalyzeRequest, AnalyzeResponse
from app.services.behavior_aggregator import BehaviorAggregator
from app.services.context_service import ContextService
from app.services.llm_classifier import LLMClassifier
from app.services.rule_engine import RuleEngine
from app.settings import Settings
from app.utils.slang import normalize_slang

logger = logging.getLogger(__name__)

UNCERTAIN_LOW = 0.20
UNCERTAIN_HIGH = 0.75


class BehaviorAnalyzer:
    def __init__(
        self,
        context_service: ContextService,
        settings: Settings | None = None,
        rule_engine: RuleEngine | None = None,
        llm_classifier: LLMClassifier | None = None,
        behavior_aggregator: BehaviorAggregator | None = None,
    ) -> None:
        self.context_service = context_service
        self._settings = settings
        self.rule_engine = rule_engine or RuleEngine()
        self.llm_classifier = llm_classifier or (
            LLMClassifier(settings) if settings is not None else None
        )
        self.behavior_aggregator = behavior_aggregator or (
            BehaviorAggregator(settings) if settings is not None else None
        )
        self.sentiment_pipeline = pipeline(
            "sentiment-analysis",
            model="cardiffnlp/twitter-roberta-base-sentiment-latest",
            truncation=True,
        )
        self.toxicity_pipeline = pipeline(
            "text-classification",
            model="unitary/toxic-bert",
            truncation=True,
        )

    def analyze(self, payload: AnalyzeRequest) -> AnalyzeResponse:
        base_context = self.context_service.recent(payload.session_id, limit=2)
        supplied_context = payload.context[-2:] if payload.context else []
        context_messages = [*(base_context or []), *(supplied_context or [])]

        normalized_current = normalize_slang(payload.message)
        if not normalized_current.strip():
            return AnalyzeResponse.safe_default()

        rule_result = self.rule_engine.analyze(normalized_current, context_messages)

        full_text = " ".join(
            part for part in [*context_messages, normalized_current] if part
        ).strip()

        with torch.no_grad():
            sentiment_pred = self._predict_sentiment(full_text)
            toxicity_pred = self._predict_toxicity(normalized_current)

        sentiment_label = sentiment_pred["label"]
        sentiment_conf = sentiment_pred["score"]
        model_toxicity = toxicity_pred["toxicity_score"]
        toxicity_conf = toxicity_pred["confidence"]
        logger.info("[AI_MODEL] Toxic-BERT score=%.2f", model_toxicity)

        current_toxicity = model_toxicity
        current_intent: str | None = None
        llm_confidence: float | None = None
        rule_flags = list(rule_result.get("flags") or [])

        if rule_result.get("force_toxicity") is not None:
            current_toxicity = float(rule_result["force_toxicity"])
        elif self._should_use_llm(model_toxicity, rule_result):
            llm_result = (
                self.llm_classifier.classify(normalized_current, context_messages)
                if self.llm_classifier is not None
                else None
            )
            if llm_result is not None:
                current_toxicity = float(llm_result["toxicity_score"])
                current_intent = str(llm_result["intent"])
                llm_confidence = float(llm_result["confidence"])
                if llm_result.get("flags"):
                    rule_flags = sorted(set(rule_flags) | set(llm_result["flags"]))

        forced_neutral = rule_result.get("force_toxicity") == 0.0

        historical_avg = 0.0
        if self.behavior_aggregator is not None:
            prior = self.behavior_aggregator.get_summary(
                payload.session_id, payload.fingerprint_hash
            )
            historical_avg = float(prior.get("average_toxicity", 0.0))

        intent = self._resolve_intent(
            sentiment_label=sentiment_label,
            toxicity=current_toxicity,
            rule_result=rule_result,
            rule_flags=rule_flags,
            llm_intent=current_intent,
        )

        if forced_neutral:
            final_toxicity = 0.0
        else:
            final_toxicity = 0.85 * current_toxicity + 0.15 * historical_avg
            final_toxicity = max(0.0, min(1.0, final_toxicity))

        logger.info(
            "[AI_AGGREGATE] historical_avg=%.2f final=%.2f",
            historical_avg,
            final_toxicity,
        )

        flags = self._resolve_flags(
            message=normalized_current,
            toxicity=final_toxicity,
            rule_flags=rule_flags,
        )

        base_conf = (sentiment_conf + toxicity_conf) / 2.0
        if llm_confidence is not None:
            base_conf = (base_conf + llm_confidence) / 2.0
        confidence = round(
            min(1.0, base_conf + float(rule_result.get("confidence_boost", 0.0))),
            4,
        )

        if self.behavior_aggregator is not None:
            self.behavior_aggregator.update(
                payload.session_id,
                payload.fingerprint_hash,
                final_toxicity,
                intent,
            )

        self.context_service.append(payload.session_id, payload.message)

        response = AnalyzeResponse(
            toxicity_score=round(final_toxicity, 4),
            sentiment=sentiment_label,
            intent=intent,
            confidence=confidence,
            flags=flags,
        )
        logger.info(
            "[AI_FINAL] toxicity=%.2f intent=%s flags=%s",
            response.toxicity_score,
            response.intent,
            response.flags,
        )
        return response

    @staticmethod
    def _should_use_llm(model_toxicity: float, rule_result: dict[str, Any]) -> bool:
        in_band = UNCERTAIN_LOW <= model_toxicity <= UNCERTAIN_HIGH
        ambiguous = bool(rule_result.get("ambiguous"))
        return in_band or ambiguous

    def _resolve_intent(
        self,
        sentiment_label: str,
        toxicity: float,
        rule_result: dict[str, Any],
        rule_flags: list[str],
        llm_intent: str | None,
    ) -> str:
        flag_set = set(rule_flags)
        if "threat" in flag_set:
            return "threatening"
        if "spam" in flag_set:
            return "spam"
        if rule_result.get("force_intent"):
            return str(rule_result["force_intent"])
        if llm_intent and llm_intent in {
            "friendly",
            "neutral",
            "defensive",
            "sarcastic",
            "frustrated",
            "aggressive",
            "threatening",
            "spam",
        }:
            return llm_intent
        if toxicity > 0.85:
            return "aggressive"
        if toxicity > 0.60:
            return "frustrated"
        if sentiment_label == "positive" and toxicity < 0.20:
            return "friendly"
        return "neutral"

    @staticmethod
    def _resolve_flags(
        message: str,
        toxicity: float,
        rule_flags: list[str],
    ) -> list[str]:
        flags: set[str] = set(rule_flags)
        flags.discard("none")
        if toxicity > 0.55:
            flags.add("abuse")
        if not flags:
            return ["none"]
        return sorted(flags)

    def _predict_sentiment(self, text: str) -> dict[str, Any]:
        raw = self.sentiment_pipeline(text)[0]
        label = str(raw.get("label", "neutral")).lower()
        if "pos" in label:
            normalized = "positive"
        elif "neg" in label:
            normalized = "negative"
        else:
            normalized = "neutral"
        return {"label": normalized, "score": float(raw.get("score", 0.0))}

    def _predict_toxicity(self, text: str) -> dict[str, float]:
        raw = self.toxicity_pipeline(text)[0]
        label = str(raw.get("label", "")).lower()
        score = float(raw.get("score", 0.0))

        if "non" in label or label.endswith("0"):
            toxicity = 1.0 - score
            confidence = max(score, toxicity)
        else:
            toxicity = score
            confidence = max(score, 1.0 - score)

        return {"toxicity_score": max(0.0, min(1.0, toxicity)), "confidence": max(0.0, min(1.0, confidence))}

    @staticmethod
    def fallback_message_id(session_id: str, message: str) -> str:
        digest = hashlib.sha256(f"{session_id}:{message}".encode("utf-8")).hexdigest()
        return digest[:16]
