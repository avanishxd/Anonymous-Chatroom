# Anonymous Chatroom - Deep Project Progress Report

Date: 2026-04-16  
Workspace: `X:/Anonymous-Chatroom`

## 1) What this project is about

This repository implements an anonymous, interest-based 1:1 chat platform with:

- A React SPA frontend for onboarding, interest selection, matching, and chat UI.
- A Spring Boot backend for session initialization, matchmaking, WebSocket chat transport, Redis-backed short-lived chat history, and async AI reputation integration.
- A Python FastAPI microservice (`reputation-service`) for message charm/reputation scoring.
- Redis for matchmaking queues, rate limiting, chat history cache, and pub/sub match events.
- MongoDB wired in infrastructure/config but currently not used by backend code paths.

Primary product goals reflected in code:

- No user login.
- One active session per device (best effort, currently in-memory on backend node).
- Near real-time anonymous chat.
- Short-lived message storage (Redis TTL).
- Live charm/reputation score per message.

## 2) Repository structure and service boundaries

- `frontend/` - React client (routing, fingerprint generation, match flow, chat UI, STOMP/SockJS client).
- `backend/` - Spring Boot app (REST + STOMP over SockJS, Redis integrations, AI reputation bridge).
- `reputation-service/` - FastAPI microservice for text scoring.
- `docker-compose.yml` - local orchestrator for MongoDB, Redis, reputation service, backend, frontend.
- `.env` - environment defaults for CORS, reCAPTCHA, reputation thresholds, and service wiring.
- `ai-service.md` - theory/presentation note describing charm scoring as an NLP classification framing.

## 3) Exact runtime and dependency versions

### 3.1 Infrastructure/runtime images

- Docker Compose schema: `3.8`
- MongoDB image: `mongo:7.0`
- Redis image: `redis:7.0-alpine` (AOF enabled via `redis-server --appendonly yes`)
- Backend build image: `eclipse-temurin:17-jdk`
- Backend runtime image: `eclipse-temurin:17-jre-alpine`
- Frontend build image: `node:20-alpine`
- Frontend runtime image: `nginx:alpine`
- Reputation runtime image: `python:3.12-slim`

### 3.2 Backend (Java/Spring)

- Spring Boot parent: `3.2.5`
- Java: `17`
- Lombok: `1.18.36`
- Maven wrapper:
  - Wrapper version: `3.3.4`
  - Maven distribution: `3.9.12`
- Major starters:
  - `spring-boot-starter-web`
  - `spring-boot-starter-websocket`
  - `spring-boot-starter-data-redis`
  - `spring-boot-starter-data-mongodb`
  - `spring-boot-starter-test`

### 3.3 Frontend (React)

Declared in `frontend/package.json`:

- `react` `^19.2.4`
- `react-dom` `^19.2.4`
- `react-router-dom` `^6.22.0`
- `@fingerprintjs/fingerprintjs` `^5.0.1`
- `react-google-recaptcha` `^3.1.0`
- `socket.io-client` `^4.7.5`
- `sockjs-client` `^1.6.1`
- `@stomp/stompjs` `^7.0.0`
- `lucide-react` `^0.447.0`
- `react-scripts` `5.0.1`
- `web-vitals` `^2.1.4`

Observed in `frontend/package-lock.json` (resolved):

- `react` `19.2.4`
- `react-dom` `19.2.4`
- `react-router-dom` `6.30.3` (newer than package.json range text suggests)
- `@fingerprintjs/fingerprintjs` `5.0.1`
- `react-google-recaptcha` `3.1.0`
- `socket.io-client` `4.8.3`

Important lock consistency note:

- `package.json` includes `@stomp/stompjs`, `lucide-react`, and `sockjs-client`, but these do not appear as top-level resolved entries in current lockfile snapshot.
- Because `ChatPage.js` imports all three, this indicates the lockfile may be stale/incomplete relative to current source code.

### 3.4 Reputation service (Python)

- FastAPI `0.115.6`
- Uvicorn `0.32.1`
- Pydantic `2.10.3`
- pydantic-settings `2.6.1`
- vaderSentiment `3.3.2`
- Service API version string: `1.0.0` (FastAPI app metadata)

## 4) End-to-end architecture and request/message flow

1. User opens frontend (served by Nginx in Docker deployment).  
2. Frontend generates device fingerprint hash and calls backend `POST /api/session/init`.  
3. Backend returns a session token and stores token->fingerprint mapping in memory.  
4. User selects interest + passes reCAPTCHA client check and calls `POST /api/match`.  
5. Backend places user in Redis interest queue and long-polls via `DeferredResult` for up to 30s.  
6. Scheduled backend worker pops pairs from Redis queues and publishes match events via Redis pub/sub channel.  
7. Matched clients receive roomId and navigate to chat.  
8. Frontend connects SockJS/STOMP to `/ws` with `sessionToken` header.  
9. Backend STOMP interceptor validates token and injects canonical fingerprint into socket session attributes.  
10. Chat messages are published to `/app/chat/{roomId}/sendMessage`; backend stamps sender/timestamp/id, stores in Redis, broadcasts to `/topic/room/{roomId}`.  
11. Backend asynchronously sends message text to reputation service (`/v1/analyze`) and broadcasts result to `/topic/room/{roomId}/reputation`.  
12. Frontend merges reputation events into corresponding messages and renders charm chip.

## 5) Frontend implementation details

## 5.1 App bootstrap and routing

- `App.js` initializes fingerprint and backend session token on startup.
- Restores `matchData` from `sessionStorage` to support page refresh continuity.
- Routes:
  - `/` -> `LandingPage`
  - `/interests` -> `InterestPage`
  - `/chat` -> `ChatPage`
  - `/blocked` -> `BlockedPage`
- Blocks navigation to normal routes when session init fails.

## 5.2 Fingerprinting deep dive

File: `frontend/src/utils/fingerprint.js`

- Uses FingerprintJS (`FingerprintJS.load()`, `fp.get()`) to retrieve stable `visitorId`.
- Hashes `visitorId` using SHA-256 via `crypto.subtle` when available.
- If secure crypto is unavailable (non-HTTPS contexts), falls back to custom non-cryptographic hash routine.
- If FingerprintJS fails entirely, generates random fallback ID and hashes it.
- Returned value is `fingerprintHash` sent to backend for session initialization and matchmaking identity.

Behavioral implications:

- Browser/device identification is pseudonymous (hash), not account-based.
- Hash quality depends on execution context:
  - strong hash in secure contexts
  - weak fallback hash in non-secure contexts
- No server-side re-hashing or signing of incoming fingerprint hash is applied.

## 5.3 Interest/match UX and anti-abuse inputs

File: `InterestPage.js`

- User must choose one of 8 interests.
- Requires reCAPTCHA completion before match call.
- Runs client-only "secure connection" gate (accepts HTTPS or local/private LAN).
- Sends payload to backend:
  - `fingerprint`
  - `interest`
  - `recaptchaToken`
- Uses 30-second abort timeout client-side.
- Interprets backend "blocked/active session" message as redirect to blocked page.

Important backend alignment note:

- `recaptchaToken` is collected and transmitted but not currently validated server-side.

## 5.4 Chat transport and UI state logic

File: `ChatPage.js`

- Uses SockJS + STOMP client and subscribes to:
  - `/topic/room/{roomId}` (chat stream)
  - `/topic/room/{roomId}/reputation` (charm score updates)
- On connect, fetches chat history from `GET /api/chat/history/{roomId}` with `X-Session-Token`.
- Sends:
  - JOIN event (`/app/chat/{roomId}/addUser`)
  - CHAT events (`/app/chat/{roomId}/sendMessage`)
- Handles race condition where reputation event arrives before message by temporarily buffering in `pendingReputationRef`.
- `Leave` button calls `POST /api/leave` and clears local match state.

## 5.5 Frontend serving/deployment

- In Docker, frontend served by Nginx:
  - `/` -> SPA static files with history fallback to `index.html`
  - `/api/` proxied to backend `http://backend:8080`
  - `/ws` proxied with upgrade headers to backend WebSocket endpoint
- `getApiBase()` resolves API base as:
  - `REACT_APP_API_URL` if provided
  - else current origin (Nginx mode)
  - special dev fallback `http://localhost:8080` from CRA `localhost:3000`.

## 6) Backend implementation details

## 6.1 Application and configuration

- Main app: `@SpringBootApplication`, `@EnableScheduling`.
- Async processing enabled via `@EnableAsync`.
- Async executor (`taskExecutor`):
  - core pool 2, max 8, queue 500, thread prefix `reputation-`.

## 6.2 CORS and WebSocket origin control

- CORS origins parsed from `app.cors.allowed-origins` (comma-separated env).
- MVC CORS configured for `/api/**`.
- `CorsConfigurationSource` applied to `/**`.
- STOMP endpoint `/ws` uses `setAllowedOriginPatterns` from same origin list.

## 6.3 Session lifecycle and auth model

Files: `SessionController`, `SessionService`, `WebSocketConfig`

- Session init endpoint: `POST /api/session/init` with `fingerprintHash`.
- Session token generated as SHA-256(fingerprintHash + serverSalt + random UUID).
- Active sessions stored in in-memory `ConcurrentHashMap<token, fingerprint>`.
- WebSocket CONNECT requires `sessionToken` header:
  - invalid/missing token -> connection rejected (`MessageDeliveryException`)
  - valid token -> fingerprint attached to socket session attrs.

Important behavior notes:

- Session state is in-memory only (not Redis/Mongo); restart clears sessions.
- Config value `SESSION_TIMEOUT_MINUTES` is present but not enforced in `SessionService`.

## 6.4 Matchmaking implementation

File: `MatchService`, endpoint in `MatchController`

- `POST /api/match`:
  - rate-limited (token bucket)
  - opens 30s `DeferredResult`
  - enqueues user to Redis list `interest_queue:{interest}`
- Scheduler every 2s scans keys `interest_queue:*` and pops two users FIFO.
- On match:
  - generates room UUID
  - publishes match event to Redis pub/sub channel `match_events`
- Each backend instance listens to `match_events` and resolves any locally held pending requests.

Current constraints and gaps:

- Active-session enforcement (`activeFingerprints`) is also in-memory, per instance.
- `activeSessions` map in `MatchService` is read by status endpoint but never populated with room assignments, so `GET /api/status/{fingerprint}` may report empty `sessionId`.
- Queue scan uses Redis `KEYS`, which is simple but can be expensive at scale.

## 6.5 Rate limiting

File: `RateLimiterService`

- Implements token bucket in Redis via Lua script.
- Redis key: `rate:{actionType}:{identifier}`
- Stores hash fields:
  - `tokens`
  - `timestamp`
- Expires limiter keys automatically (`EXPIRE` based on bucket refill horizon).
- `MatchController` uses:
  - identifier: fingerprint
  - actionType: `matchmaking`
  - rate: `10 tokens/sec`
  - capacity: `10`

This allows bursts up to 10 immediately and then refill at 10/sec.

## 6.6 Chat persistence and retrieval

File: `ChatService`

- Stores messages as JSON in Redis list `chat:{roomId}`.
- Sliding TTL: every new message refreshes key expiry to 10 minutes.
- History endpoint (`ChatHistoryController`) returns all list messages still within TTL.
- `clearChatHistory` exists but is not currently wired to leave/completion lifecycle.

## 6.7 WebSocket chat and reputation broadcast

File: `ChatController`

- `sendMessage` flow:
  - rejects if no validated socket fingerprint
  - overwrites sender with server-side fingerprint (prevents spoofing)
  - sets roomId, timestamp, and UUID if message id missing
  - stores message in Redis
  - triggers async reputation analysis
  - returns message to room topic
- `addUser` flow similarly normalizes sender and emits JOIN event.

## 6.8 Reputation integration from backend

Files: `ReputationIntegrationClient`, `ReputationAsyncService`

- Uses Spring `RestClient` configured with base URL + connect/read timeout.
- Endpoint path from config (`app.reputation.path-analyze`, default `/v1/analyze`).
- Optional internal header `X-Internal-Api-Key` included when configured.
- On response `{score,label}`, backend publishes `ReputationEventPayload` to:
  - `/topic/room/{roomId}/reputation`.
- Processing is asynchronous (`@Async`) and non-blocking to chat send path.

Failure behavior:

- If reputation service call fails, chat message still proceeds; only reputation badge is missing.

## 7) Reputation service implementation deep dive

## 7.1 API surface

File: `reputation-service/app/main.py`

- `GET /health` -> `{ "status": "ok" }`
- `POST /v1/analyze`:
  - body: `{ text, messageId }`
  - response: `{ score, label }`
- Optional internal API key enforcement:
  - if `REPUTATION_INTERNAL_API_KEY` non-empty, request must include matching `X-Internal-Api-Key`.

## 7.2 Scoring logic

File: `reputation-service/app/scoring.py`

Decision tree:

1. Empty text -> neutral score.
2. Normalize text and check safety hard-override phrases (`REPUTATION_KEYWORDS_EXTREME_NEGATIVE`):
   - any match -> extreme negative score.
3. If `REPUTATION_USE_VADER=true`:
   - run VADER compound sentiment
   - map by thresholds:
     - >= strong positive threshold -> strong positive score
     - >= positive threshold -> positive score
     - <= extreme negative threshold -> extreme negative score
     - <= negative threshold -> negative score
     - else neutral
4. Else fallback to keyword tiers (legacy mode).

Default score mapping from env:

- extreme negative `-3`
- negative `-1`
- neutral `0`
- positive `1`
- strong positive `2`

## 7.3 Runtime config model

File: `settings.py`

- Pure env-driven configuration with Pydantic settings.
- Cached via `@lru_cache`.
- Includes service host/port, auth key, score values, VADER thresholds, and keyword lists.

## 8) Redis: exactly what is stored and why

Redis is heavily used and currently the real system-of-record for active runtime state:

1. Match queues
   - Keys: `interest_queue:{interest}`
   - Type: List of JSON `{ fingerprint, timestamp }`
   - Purpose: waiting users by topic

2. Match event bus
   - Channel: `match_events`
   - Type: Pub/Sub payload `{ user1, user2, roomId }`
   - Purpose: resolve deferred HTTP requests across instances

3. Chat history
   - Keys: `chat:{roomId}`
   - Type: List of serialized `ChatMessage`
   - TTL: 10 min, refreshed on each new message (sliding)
   - Purpose: reconnection history window

4. Rate limiter buckets
   - Keys: `rate:{action}:{identifier}`
   - Type: Hash (`tokens`, `timestamp`) + expiry
   - Purpose: abuse resistance on matchmaking endpoint

## 9) MongoDB: current state of implementation

MongoDB is configured at infra and dependency level but appears unused in code paths:

- `docker-compose` starts `mongodb` and backend receives Mongo URI/database env.
- Backend includes `spring-boot-starter-data-mongodb`.
- No `@Document` entities, repositories, or Mongo operations were found in backend source.

Conclusion:

- MongoDB is provisioned but currently dormant in this snapshot.
- Persistent user/session/chat domain storage has not been implemented in Mongo yet.

## 10) Security/anonymity controls present vs missing

## Present

- Device fingerprint-derived pseudo-identity (no account login).
- Session token requirement for WebSocket CONNECT.
- Server-side sender override from validated session fingerprint.
- Redis token-bucket rate limiting.
- Configurable CORS origin allowlist.
- Optional internal service API key between backend and reputation service.

## Missing/partial

- reCAPTCHA token is not verified by backend despite being collected client-side.
- Session timeout config exists but no expiration enforcement in `SessionService`.
- One-session-per-device is in-memory per backend instance, not globally consistent.
- Sessions are not persisted; backend restart invalidates all current sessions.
- MongoDB-backed persistence not yet implemented.
- Default test key values present in `.env` (good for dev only; must rotate for production).

## 11) What has been implemented so far (status view)

## Completed core pieces

- Multi-service Dockerized architecture with frontend/backend/reputation/Redis/Mongo containers.
- Anonymous session init flow from frontend to backend.
- Interest-based matchmaking pipeline using Redis queues and scheduled worker.
- Real-time chat over STOMP/SockJS.
- Redis-backed short-lived chat history retrieval.
- AI/reputation scoring microservice integration with async broadcast to chat clients.
- Fingerprinting utility integrated into frontend onboarding.

## Partially implemented / in-progress signals

- MongoDB integration scaffolded but no domain persistence usage.
- Session timeout parameter present but not active.
- Recaptcha secret configured but backend verification missing.
- Status/session tracking map in matchmaking service not fully wired (`sessionId` not populated).
- Dependency lock synchronization appears incomplete for some frontend imports.
- Automated tests are minimal and stale relative to app behavior (CRA default test remains).

## 12) Environment variables and behavior mapping (high value)

Key backend/app variables:

- `CORS_ALLOWED_ORIGINS` -> controls REST + WS allowed origins.
- `APP_SERVER_SALT` -> entropy for session token hashing.
- `SPRING_REDIS_HOST`/`SPRING_REDIS_PORT` -> Redis connectivity.
- `SPRING_DATA_MONGODB_URI` -> Mongo connectivity (currently unused by code logic).
- `REPUTATION_SERVICE_URL`, `REPUTATION_SERVICE_TIMEOUT_MS`, `REPUTATION_SERVICE_ANALYZE_PATH` -> backend->AI call behavior.
- `REPUTATION_INTERNAL_API_KEY` -> optional internal auth header.
- `RECAPTCHA_SECRET_KEY` -> configured, but no consuming verification code currently.

Key reputation variables:

- `REPUTATION_USE_VADER` and threshold vars define sentiment mapping sensitivity.
- `REPUTATION_KEYWORDS_EXTREME_NEGATIVE` provides hard safety override list.
- Score value env vars allow remapping output without code changes.

## 13) Notes from Markdown docs

- `README.md` is currently minimal (title only).
- `frontend/README.md` is default CRA starter documentation.
- `ai-service.md` documents theoretical ML framing (five-class charm scoring using transformer-style model narrative), while actual implemented scoring in code is VADER/keyword rule-based service.

## 14) Practical next technical milestones (derived from current state)

1. Implement backend reCAPTCHA verification using `RECAPTCHA_SECRET_KEY`.
2. Move session/match active state to Redis (or Mongo) for multi-instance consistency.
3. Implement true session expiry using `SESSION_TIMEOUT_MINUTES`.
4. Decide and implement MongoDB domain model (if persistence beyond Redis TTL is required).
5. Sync frontend lockfile with imports (`npm install` then commit lock updates).
6. Add real tests for session auth, match flow, Redis TTL behavior, and reputation API fallback behavior.

---

This report is based on a full read-through of project markdown files, backend/frontend/reputation service source, Docker and env configuration, and dependency manifests/locks present in the current workspace snapshot.
