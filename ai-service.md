# AI Moderation & Behavior Analysis Service

This document describes the **implemented** AI behavior-analysis microservice used by the Anonymous Chatroom. The code lives in `reputation-service/` and runs in Docker as the **`ai-service`** container (port 8000, internal network only).

## 1. Purpose

The AI service is a **real-time behavior analysis** engine—not a standalone chatbot. For each chat message it:

- Estimates **toxicity** (0–1).
- Classifies **sentiment** (positive / neutral / negative).
- Infers **intent** (friendly, neutral, defensive, sarcastic, frustrated, aggressive, threatening, spam) using rules, models, and optional LLM.
- Emits **flags** (abuse, insult, threat, spam, or none).

Results are consumed by the Spring Boot backend to update **trust scores**, trigger **warnings/mutes/disconnects**, and broadcast analysis to the room over WebSocket. Message delivery is **never blocked** waiting on AI.

Inference uses two Hugging Face transformer models plus a **rule engine**; an optional **DeepSeek** LLM fallback handles uncertain scores (disabled without `DEEPSEEK_API_KEY`).

## 2. Technology Stack

| Component | Version / choice |
|-----------|----------------|
| Runtime | Python 3.12 (`python:3.12-slim` image) |
| API framework | FastAPI `0.115.6`, Uvicorn `0.32.1` |
| ML | PyTorch `2.5.1` (CPU wheel), Hugging Face `transformers` `4.47.1` |
| Schemas / config | Pydantic `2.10.3`, pydantic-settings `2.6.1` |
| Optional cache | Redis `5.2.1` (analysis snippets + rolling behavior history) |
| HTTP client | `httpx` `0.28.1` (DeepSeek API, optional) |
| Service version | `2.0.0` (`app/main.py`) |

Models are **pre-downloaded at image build time** in the Dockerfile so cold starts do not hit Hugging Face on every deploy.

## 3. Models & Inference Parameters

Two Hugging Face pipelines are created once at startup via `transformers.pipeline`:

### 3.1 Sentiment — `cardiffnlp/twitter-roberta-base-sentiment-latest`

- **Pipeline task:** `sentiment-analysis`
- **Options:** `truncation=True` (long context is truncated to model max length)
- **Output normalization:** RoBERTa labels are mapped to `positive`, `negative`, or `neutral` (e.g. labels containing `pos` / `neg`).

### 3.2 Toxicity — `unitary/toxic-bert`

- **Pipeline task:** `text-classification`
- **Input:** **normalized current message only** — prior context is never passed to Toxic-BERT (fixes false positives on replies like `What?` after toxic context).
- **Options:** `truncation=True`
- **Output normalization:** Toxic-BERT label variants are converted to a **toxicity probability** in `[0, 1]`. If the label looks non-toxic (`non` in label or ends with `0`), toxicity is `1.0 - score`; otherwise toxicity equals `score`.

### 3.3 Inference execution

- Wrapped in **`torch.no_grad()`** for lower memory use and faster forward passes.
- Models load on a **background thread** at startup so `/health` can respond before weights are ready; until then `/analyze` returns a safe default (see §8).
- Default PyTorch/transformers batch size is **1** (single string per request); no custom temperature or sampling (classification only).

## 4. Request & Response Contract

### 4.1 HTTP API

| Endpoint | Method | Notes |
|----------|--------|--------|
| `/analyze` | `POST` | Primary endpoint (backend default) |
| `/v1/analyze` | `POST` | Backward-compatible alias (same behavior) |
| `/health` | `GET` | `{ "status": "ok", "model_ready": true/false }` |

**Authentication (optional):** If `REPUTATION_INTERNAL_API_KEY` is set, requests must include header `X-Internal-Api-Key` with the same value. If unset, auth is disabled.

### 4.2 Request body (JSON)

Backend sends (`ReputationAnalyzeRequest` / `AnalyzeRequest`):

```json
{
  "sessionId": "<room-id>",
  "fingerprintHash": "<anonymous-user-fingerprint>",
  "message": "current message text",
  "context": ["previous message 1", "previous message 2"],
  "messageId": "<message-uuid>"
}
```

- `sessionId` — chat room ID (also used for in-service context deque).
- `fingerprintHash` — sender fingerprint (passed through; not used inside the analyzer today).
- `context` — up to the **last 2** strings from backend chat history (see integration below).
- `messageId` — used for Redis cache key; if missing, a 16-char SHA-256 fallback is derived from `sessionId` + `message`.

### 4.3 Response body (JSON)

```json
{
  "toxicity_score": 0.15,
  "sentiment": "positive",
  "intent": "friendly",
  "confidence": 0.92,
  "flags": ["none"]
}
```

| Field | Description |
|-------|-------------|
| `toxicity_score` | Float `0.0–1.0`, rounded to 4 decimals |
| `sentiment` | `positive` \| `neutral` \| `negative` |
| `intent` | `friendly`, `neutral`, `defensive`, `sarcastic`, `frustrated`, `aggressive`, `threatening`, `spam` |
| `confidence` | Blend of sentiment/toxicity (and LLM if used), plus rule boost; rounded to 4 decimals |
| `flags` | Sorted: `abuse`, `insult`, `threat`, `spam`, or `none` |

**Safe default** (models not ready, empty text, or unhandled error):

```json
{
  "toxicity_score": 0.0,
  "sentiment": "neutral",
  "intent": "neutral",
  "confidence": 0.0,
  "flags": ["none"]
}
```

## 5. Processing Pipeline

For each `POST /analyze` call, `BehaviorAnalyzer.analyze()` runs:

```
Incoming message
  → Rule engine (first)
  → Sentiment model on context + current message
  → Toxic-BERT on CURRENT message only
  → Optional DeepSeek if score ∈ [0.20, 0.75] or ambiguous context
  → Intent resolution (on current score, before smoothing)
  → Temporal smoothing (85% current + 15% rolling average) → response `toxicity_score`
  → Final flags (abuse uses smoothed score)
  → Redis behavior history update
  → Response (unchanged JSON schema)
```

1. **Load context** — up to 2 in-memory + 2 from request `context`.
2. **Normalize slang** on the current message (`app/utils/slang.py`).
3. **Rule engine** (`app/services/rule_engine.py`) — neutral short replies, threat/insult/spam heuristics; may force `toxicity=0` and `intent=defensive`.
4. **Sentiment** — RoBERTa on `full_text` (context + current).
5. **Toxicity** — Toxic-BERT on **`normalized_current` only** (context does not affect the score).
6. **DeepSeek fallback** (optional) — when Toxic-BERT is uncertain or rules mark ambiguity; failures fall back to model score.
7. **Smoothing** — if rules forced neutral, `toxicity_score=0`; else `0.85 × current + 0.15 × historical_avg` from Redis key `behavior:{sessionId}:{fingerprintHash}` (TTL **24 h**).
8. **Intent & flags** — priority: threat → spam → rule-forced → LLM → toxicity bands → friendly/neutral.
9. **Append** message to in-service context deque; **cache** `ai:{sessionId}:{messageId}` as before.

### 5.1 Slang & informal language (rule layer)

Applied to the **current message** before concatenation:

| Pattern | Behavior |
|---------|----------|
| `wtf` | If playful context (`lol`, `haha`, `bro`, `bruh`) or `?` → replaced with `surprised expression`; else `angry expression` |
| `crazy` | If positive context words (`bro`, `lol`, `awesome`, …) → `wildly impressive`; if aggressive words nearby → `unstable`; otherwise unchanged |

Positive/aggressive word lists are fixed sets in `slang.py` (not learned).

## 6. Rule Engine & Intent Resolution

### 6.1 Rule engine (`rule_engine.py`)

| Rule | Effect |
|------|--------|
| Neutral short replies (`what?`, `ok`, `huh?`, …) | `force_toxicity=0`, `force_intent=defensive`, `flags=["none"]` |
| Threat phrases | `flags += threat` |
| Insult words | `flags += insult` |
| Spam (char repeat >8, word repeat ≥5, len >2000) | `flags += spam` |
| Ambiguous | Prior context has toxic hints + short message → may trigger DeepSeek |

### 6.2 Intent (after smoothing)

| Priority | Intent |
|----------|--------|
| 1 | `threatening` if `threat` flag |
| 2 | `spam` if `spam` flag |
| 3 | Rule-forced intent (e.g. `defensive`) |
| 4 | LLM intent when DeepSeek ran successfully |
| 5 | `aggressive` if toxicity > 0.85 |
| 6 | `frustrated` if toxicity > 0.60 |
| 7 | `friendly` if sentiment positive and toxicity < 0.20 |
| 8 | `neutral` otherwise |

### 6.3 Flags (final)

| Flag | Condition |
|------|-----------|
| `abuse` | Final toxicity > 0.55 |
| `insult` / `threat` / `spam` | From rule engine (and LLM when used) |
| `none` | No other flags |

## 7. Integration with Backend

```mermaid
sequenceDiagram
    participant Client
    participant Backend
    participant AI as ai-service
    participant Redis

    Client->>Backend: WebSocket CHAT message
    Backend->>Client: Message delivered (immediate)
    Backend->>Backend: MessageSentEvent (async)
    Backend->>AI: POST /analyze + context
    AI->>Redis: Optional cache write
    AI-->>Backend: AnalyzeResponse
    Backend->>Client: /topic/room/{id}/reputation
    Backend->>Backend: Trust score / moderation actions
```

**Flow (`ReputationEventListener`):**

1. User sends a `CHAT` message; backend publishes `MessageSentEvent`.
2. **`@Async`** listener loads **2** recent room messages via `ChatService.getRecentContextMessages(roomId, messageId, 2)`.
3. `ReputationIntegrationClient` calls `POST {AI_SERVICE_URL}/analyze` with 5 s connect/read timeout (`REPUTATION_SERVICE_TIMEOUT_MS`).
4. Result is broadcast to `/topic/room/{roomId}/reputation`.
5. If the HTTP call **succeeds**, `ReputationEngineService.applyAiBehaviorScore()` adjusts trust; if it **fails**, trust is **not** changed (fail-safe neutral).
6. Moderation side effects use backend thresholds (§7.1).

**Docker networking:** Backend uses `AI_SERVICE_URL` / `REPUTATION_SERVICE_URL` (default `http://ai-service:8000`). The AI container is not published to the host by default (`expose: 8000` only).

### 7.1 Backend thresholds (downstream of AI)

Configured via `application.properties` / `.env`:

| Setting | Default | Effect |
|---------|---------|--------|
| `REPUTATION_TOXIC_THRESHOLD` | `0.8` | Publishes `ToxicMessageEvent` |
| (hard-coded in listener) | `0.7` | WebSocket `WARNING` moderation action |
| (hard-coded in listener) | `0.5` | Increments per-session toxic count; **mute** after **3** toxic messages (10 s) |
| `REPUTATION_MILD_TOXICITY_THRESHOLD` | `0.4` | Defined in config (reserved for future use) |

**Trust score penalties** (`applyAiBehaviorScore`, only when AI response is present):

| Toxicity | Trust change |
|----------|--------------|
| `> 0.85` | −6 |
| `> 0.7` | −4 |
| `> 0.5` | −2 |
| `≤ 0.5` | No change |

Trust is stored per `fingerprintHash` in Redis (`reputation:{hash}`), default score **50**, range **0–100**. Disconnect when trust **< 10**; shadow-ban bucket when **≤ 30**.

## 8. Configuration (Environment Variables)

| Variable | Default | Purpose |
|----------|---------|---------|
| `REPUTATION_SERVICE_HOST` | `0.0.0.0` | Bind address |
| `REPUTATION_SERVICE_PORT` | `8000` | Listen port |
| `REPUTATION_INTERNAL_API_KEY` | *(empty)* | Shared secret with backend; empty = no auth |
| `REPUTATION_REDIS_ENABLED` | `true` | Enable Redis cache writes |
| `REPUTATION_REDIS_HOST` | `redis` | Redis host |
| `REPUTATION_REDIS_PORT` | `6379` | Redis port |
| `REPUTATION_REDIS_DB` | `0` | Redis DB index |
| `REPUTATION_AI_RESULT_TTL_SECONDS` | `600` | TTL for `ai:{session}:{messageId}` keys |
| `BEHAVIOR_HISTORY_TTL_SECONDS` | `86400` | TTL for `behavior:{session}:{fingerprint}` rolling metrics |
| `DEEPSEEK_ENABLED` | `false` | Enable LLM fallback when API key is set |
| `DEEPSEEK_API_KEY` | *(empty)* | DeepSeek API key; empty disables LLM |
| `DEEPSEEK_MODEL` | `deepseek-chat` | Chat model name |

Backend-side (calls into this service):

| Variable | Default |
|----------|---------|
| `REPUTATION_SERVICE_ENABLED` | `true` |
| `AI_SERVICE_URL` / `REPUTATION_SERVICE_URL` | `http://ai-service:8000` |
| `REPUTATION_SERVICE_ANALYZE_PATH` | `/analyze` |
| `REPUTATION_SERVICE_TIMEOUT_MS` | `5000` |
| `REPUTATION_INTERNAL_API_KEY` | *(must match AI service if set)* |

## 9. Performance & Operations

- **Model load:** Once per process; background thread avoids blocking FastAPI startup.
- **CPU-only** PyTorch in Docker (no GPU requirement).
- **Health check:** Docker `HEALTHCHECK` hits `/health` every 15 s; compose waits for `ai-service` healthy before starting backend.
- **Target latency:** Sub-100 ms per message is the design goal on CPU for short texts; actual latency depends on hardware and cold vs warm model load.
- **State:** Analysis is stateless across restarts except optional Redis cache and in-memory per-session context (lost on restart).

## 10. Logging

Structured log prefixes for operations tracing:

| Prefix | Example |
|--------|---------|
| `[AI_RULE]` | `Neutral short reply detected: 'what?'` |
| `[AI_MODEL]` | `Toxic-BERT score=0.63` |
| `[AI_LLM]` | `DeepSeek used, score=0.02 intent=defensive` |
| `[AI_AGGREGATE]` | `historical_avg=0.18 final=0.11` |
| `[AI_FINAL]` | `toxicity=0.11 intent=defensive flags=['none']` |

## 11. Limitations & Known Gaps

- **DeepSeek is optional** — without an API key, uncertain band uses Toxic-BERT only.
- **Intent and flags are partly rule-based** — not end-to-end learned multi-task labels.
- **English-focused** models; multilingual chat is not supported.
- **In-service context** is per-process memory (max 3 messages); multi-instance deployments do not share that deque (backend still sends 2 messages per request).

## 12. Code Map

| Path | Role |
|------|------|
| `reputation-service/app/services/behavior_analyzer.py` | Orchestration pipeline |
| `reputation-service/app/services/rule_engine.py` | Pre-model heuristics |
| `reputation-service/app/services/llm_classifier.py` | Optional DeepSeek fallback |
| `reputation-service/app/services/behavior_aggregator.py` | Redis rolling behavior metrics |
| `reputation-service/app/utils/slang.py` | Slang normalization |
| `reputation-service/app/services/context_service.py` | Per-session message deque |
| `reputation-service/app/routes/analyze.py` | HTTP endpoints |
| `reputation-service/app/services/cache_service.py` | Redis per-message cache |
| `reputation-service/tests/test_moderation.py` | Unit tests (mocked models) |
| `reputation-service/Dockerfile` | Image build, model prefetch |
| `.env.example` | Environment template including DeepSeek vars |

## 13. One-Line Summary

A **CPU-based FastAPI microservice** scores **toxicity on the current message only**, uses **context for sentiment and optional DeepSeek disambiguation**, applies **rules + temporal smoothing**, and returns the same JSON contract to the backend trust pipeline.
