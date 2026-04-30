from __future__ import annotations

import hashlib
from typing import Any

import torch
from transformers import pipeline

from app.models.schemas import AnalyzeRequest, AnalyzeResponse
from app.services.context_service import ContextService
from app.utils.slang import normalize_slang


class BehaviorAnalyzer:
    def __init__(self, context_service: ContextService) -> None:
        self.context_service = context_service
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
        normalized_current = normalize_slang(payload.message)

        combined_parts = [*base_context, *supplied_context, normalized_current]
        full_text = " ".join(part for part in combined_parts if part).strip()
        if not full_text:
            return AnalyzeResponse.safe_default()

        with torch.no_grad():
            sentiment_pred = self._predict_sentiment(full_text)
            toxicity_pred = self._predict_toxicity(full_text)

        sentiment_label = sentiment_pred["label"]
        sentiment_conf = sentiment_pred["score"]
        toxicity_score = toxicity_pred["toxicity_score"]
        toxicity_conf = toxicity_pred["confidence"]
        confidence = round((sentiment_conf + toxicity_conf) / 2.0, 4)
        flags = self._extract_flags(full_text, toxicity_score)
        intent = self._infer_intent(sentiment_label, toxicity_score, flags)

        self.context_service.append(payload.session_id, payload.message)

        return AnalyzeResponse(
            toxicity_score=round(toxicity_score, 4),
            sentiment=sentiment_label,
            intent=intent,
            confidence=confidence,
            flags=flags if flags else ["none"],
        )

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

        # Toxic-BERT labels can vary; normalize to probability of toxicity.
        if "non" in label or label.endswith("0"):
            toxicity = 1.0 - score
            confidence = max(score, toxicity)
        else:
            toxicity = score
            confidence = max(score, 1.0 - score)

        return {"toxicity_score": max(0.0, min(1.0, toxicity)), "confidence": max(0.0, min(1.0, confidence))}

    def _infer_intent(self, sentiment: str, toxicity: float, flags: list[str]) -> str:
        if sentiment == "positive" and toxicity < 0.35 and flags == ["none"]:
            return "friendly"
        if toxicity > 0.7:
            return "aggressive"
        if sentiment == "positive" and toxicity >= 0.45:
            return "sarcastic"
        if sentiment == "negative" and toxicity < 0.3:
            return "sarcastic"
        return "neutral"

    def _extract_flags(self, text: str, toxicity: float) -> list[str]:
        lowered = text.lower()
        flags: set[str] = set()

        if toxicity > 0.55:
            flags.add("abuse")
        if any(phrase in lowered for phrase in {"kill you", "hurt you", "i will find you", "die"}):
            flags.add("threat")
        if any(word in lowered for word in {"idiot", "stupid", "moron", "loser", "trash"}):
            flags.add("insult")
        if not flags:
            return ["none"]
        return sorted(flags)

    @staticmethod
    def fallback_message_id(session_id: str, message: str) -> str:
        digest = hashlib.sha256(f"{session_id}:{message}".encode("utf-8")).hexdigest()
        return digest[:16]
