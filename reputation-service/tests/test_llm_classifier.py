from __future__ import annotations

from app.services.llm_classifier import LLMClassifier
from app.settings import Settings


def test_llm_disabled_without_api_key() -> None:
    settings = Settings(deepseek_enabled=True, deepseek_api_key="")
    classifier = LLMClassifier(settings)
    assert classifier.enabled is False
    assert classifier.classify("hello", []) is None
