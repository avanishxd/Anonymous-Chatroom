package chat.anonymous.app.controller;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.service.MatchService;
import chat.anonymous.app.service.RateLimiterService;
import chat.anonymous.app.service.SessionService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api")
public class MatchController {

    private static final Logger logger = LoggerFactory.getLogger(MatchController.class);

    @Autowired
    private MatchService matchService;

    @Autowired
    private RateLimiterService rateLimiterService;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private static final String SESSION_NAME_PREFIX = "session_name:";
    private static final long SESSION_NAME_TTL_MINUTES = 30L;

    private final Timer matchmakingLatencyTimer;

    public MatchController(MeterRegistry meterRegistry) {
        this.matchmakingLatencyTimer = Timer.builder("chat.matchmaking.latency")
                .description("Latency for matchmaking request completion")
                .register(meterRegistry);
    }

    @PostMapping("/match")
    public Object match(@RequestBody MatchRequest request) {
        String secureFingerprint = sessionService.secureFingerprintHash(request.getFingerprint());
        request.setFingerprint(secureFingerprint);
        logger.info("[MATCH REQUEST] fingerprint={} interest={} captchaStatus={}",
                secureFingerprint, request.getInterest(), request.getCaptchaStatus());

        if (request.getRecaptchaToken() == null
                || request.getRecaptchaToken().isBlank()
                || "captcha-fallback".equals(request.getRecaptchaToken())
                || !"verified".equalsIgnoreCase(String.valueOf(request.getCaptchaStatus()))) {
            logger.info("[CAPTCHA] fallback used for user {}", secureFingerprint);
        }

        // Store display name in Redis (temporary, session-scoped)
        String displayName = request.getDisplayName();
        if (displayName != null && !displayName.isBlank()) {
            String sanitized = displayName.trim();
            if (sanitized.length() > 20) sanitized = sanitized.substring(0, 20);
            redisTemplate.opsForValue().set(
                    SESSION_NAME_PREFIX + secureFingerprint,
                    sanitized,
                    SESSION_NAME_TTL_MINUTES, TimeUnit.MINUTES);
        }

        // Rate limit: max 3 matchmaking requests per minute per fingerprint.
        if (!rateLimiterService.isAllowed(secureFingerprint, "matchmaking", 3.0 / 60.0, 3)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("status", "error", "message", "Rate limit exceeded. Try again later."));
        }

        // Set timeout to 30 seconds
        long startNanos = System.nanoTime();
        DeferredResult<MatchResponse> deferredResult = new DeferredResult<>(30000L);
        deferredResult.onCompletion(() -> matchmakingLatencyTimer.record(System.nanoTime() - startNanos, java.util.concurrent.TimeUnit.NANOSECONDS));
        matchService.findMatch(request, deferredResult);
        return deferredResult;
    }

    @PostMapping("/leave")
    public ResponseEntity<Map<String, String>> leaveSession(@RequestBody Map<String, String> request) {
        String fingerprint = request.get("fingerprint");
        if (fingerprint != null && !fingerprint.isEmpty()) {
            matchService.leaveSession(sessionService.secureFingerprintHash(fingerprint));
            return ResponseEntity.ok(Map.of("status", "success", "message", "Session ended"));
        }
        return ResponseEntity.badRequest().body(Map.of("status", "error", "message", "Fingerprint required"));
    }

    @GetMapping("/status/{fingerprint}")
    public ResponseEntity<Map<String, Object>> checkStatus(@PathVariable String fingerprint) {
        String secureFingerprint = sessionService.secureFingerprintHash(fingerprint);
        boolean isActive = matchService.isActive(secureFingerprint);
        String sessionId = matchService.getSessionId(secureFingerprint);
        return ResponseEntity.ok(Map.of(
                "active", isActive,
                "sessionId", sessionId != null ? sessionId : ""));
    }

    @PostMapping("/match/ack")
    public ResponseEntity<Map<String, Object>> acknowledgeMatch(@RequestBody Map<String, String> request) {
        String fingerprint = request.get("fingerprint");
        String roomId = request.get("roomId");
        if (fingerprint == null || fingerprint.isBlank() || roomId == null || roomId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "error",
                    "message", "fingerprint and roomId are required"
            ));
        }
        String secureFingerprint = sessionService.secureFingerprintHash(fingerprint);
        boolean ok = matchService.acknowledgeMatch(secureFingerprint, roomId);
        if (!ok) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "status", "error",
                    "message", "Unable to acknowledge match"
            ));
        }
        MatchService.MatchRecoveryStatus status = matchService.getMatchStatus(secureFingerprint);
        return ResponseEntity.ok(Map.of(
                "status", "success",
                "roomId", status.roomId,
                "matchStatus", status.status
        ));
    }

    @GetMapping("/match/status")
    public ResponseEntity<Map<String, Object>> getMatchStatus(@RequestParam("fingerprint") String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "error",
                    "message", "fingerprint is required"
            ));
        }
        String secureFingerprint = sessionService.secureFingerprintHash(fingerprint);
        MatchService.MatchRecoveryStatus status = matchService.getMatchStatus(secureFingerprint);
        return ResponseEntity.ok(Map.of(
                "roomId", status.roomId != null ? status.roomId : "",
                "status", status.status != null ? status.status : ""
        ));
    }
}
