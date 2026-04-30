from __future__ import annotations

import logging

from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.models.schemas import AnalyzeRequest, AnalyzeResponse
from app.services.behavior_analyzer import BehaviorAnalyzer
from app.services.cache_service import CacheService
from app.settings import Settings, get_settings

router = APIRouter()
logger = logging.getLogger(__name__)


def _analyzer_dep(request: Request) -> BehaviorAnalyzer | None:
    return getattr(request.app.state, "behavior_analyzer", None)


def _cache_dep(request: Request) -> CacheService:
    return request.app.state.cache_service


def _require_internal_key(request: Request, settings: Settings) -> None:
    expected = settings.internal_api_key
    if not expected:
        return
    got = request.headers.get("X-Internal-Api-Key", "")
    if got != expected:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid internal API key")


@router.post("/analyze", response_model=AnalyzeResponse)
async def analyze(
    body: AnalyzeRequest,
    request: Request,
    analyzer: BehaviorAnalyzer = Depends(_analyzer_dep),
    cache_service: CacheService = Depends(_cache_dep),
    settings: Settings = Depends(get_settings),
) -> AnalyzeResponse:
    _require_internal_key(request, settings)
    if analyzer is None:
        logger.warning("Analyzer not ready yet, returning safe default response.")
        return AnalyzeResponse.safe_default()
    try:
        result = analyzer.analyze(body)
        message_id = body.message_id or analyzer.fallback_message_id(body.session_id, body.message)
        cache_service.store_ai_result(body.session_id, message_id, result)
        return result
    except Exception as exc:
        logger.exception("Analyze endpoint failed: %s", exc)
        # Fail-safe: never break chat flow.
        return AnalyzeResponse.safe_default()


@router.post("/v1/analyze", response_model=AnalyzeResponse)
async def analyze_legacy(
    body: AnalyzeRequest,
    request: Request,
    analyzer: BehaviorAnalyzer = Depends(_analyzer_dep),
    cache_service: CacheService = Depends(_cache_dep),
    settings: Settings = Depends(get_settings),
) -> AnalyzeResponse:
    # Backward-compatible alias for existing backend path while migrating to /analyze.
    _require_internal_key(request, settings)
    if analyzer is None:
        logger.warning("Analyzer not ready yet, returning safe default response.")
        return AnalyzeResponse.safe_default()
    try:
        result = analyzer.analyze(body)
        message_id = body.message_id or analyzer.fallback_message_id(body.session_id, body.message)
        cache_service.store_ai_result(body.session_id, message_id, result)
        return result
    except Exception as exc:
        logger.exception("Legacy analyze endpoint failed: %s", exc)
        return AnalyzeResponse.safe_default()
