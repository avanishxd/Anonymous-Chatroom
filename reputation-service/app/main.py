"""Behavior analysis microservice for anonymous chat moderation."""

from __future__ import annotations

import logging
import threading

from fastapi import FastAPI

from app.routes.analyze import router as analyze_router
from app.services.behavior_analyzer import BehaviorAnalyzer
from app.services.cache_service import CacheService
from app.services.context_service import ContextService
from app.settings import Settings, get_settings

app = FastAPI(title="Behavior analysis service", version="2.0.0")
logger = logging.getLogger(__name__)


def _load_analyzer_in_background(settings: Settings) -> None:
    try:
        app.state.behavior_analyzer = BehaviorAnalyzer(
            context_service=app.state.context_service,
            settings=settings,
        )
        app.state.model_ready = True
        logger.info("Behavior models loaded successfully.")
    except Exception as exc:  # pragma: no cover - fail-safe path
        app.state.model_ready = False
        app.state.model_error = str(exc)
        logger.exception("Failed to initialize behavior analyzer: %s", exc)


@app.on_event("startup")
def startup() -> None:
    settings = get_settings()
    app.state.settings = settings
    app.state.context_service = ContextService(max_messages=3)
    app.state.behavior_analyzer = None
    app.state.cache_service = CacheService(settings=settings)
    app.state.model_ready = False
    app.state.model_error = ""
    threading.Thread(
        target=_load_analyzer_in_background,
        args=(settings,),
        daemon=True,
    ).start()


@app.get("/health")
def health() -> dict[str, str | bool]:
    return {
        "status": "ok",
        "model_ready": bool(getattr(app.state, "model_ready", False)),
    }


app.include_router(analyze_router)
