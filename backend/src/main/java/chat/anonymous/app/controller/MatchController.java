package chat.anonymous.app.controller;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.service.MatchService;
import chat.anonymous.app.service.RateLimiterService;
import chat.anonymous.app.service.SessionService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class MatchController {

    @Autowired
    private MatchService matchService;

    @Autowired
    private RateLimiterService rateLimiterService;

    @Autowired
    private SessionService sessionService;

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
}
