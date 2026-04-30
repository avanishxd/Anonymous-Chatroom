from __future__ import annotations

from pydantic import BaseModel, ConfigDict, Field


class AnalyzeRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    session_id: str = Field(alias="sessionId")
    fingerprint_hash: str = Field(alias="fingerprintHash")
    message: str
    context: list[str] = Field(default_factory=list)
    message_id: str | None = Field(default=None, alias="messageId")


class AnalyzeResponse(BaseModel):
    toxicity_score: float = Field(alias="toxicity_score")
    sentiment: str
    intent: str
    confidence: float
    flags: list[str]

    @staticmethod
    def safe_default() -> "AnalyzeResponse":
        return AnalyzeResponse(
            toxicity_score=0.0,
            sentiment="neutral",
            intent="neutral",
            confidence=0.0,
            flags=["none"],
        )
