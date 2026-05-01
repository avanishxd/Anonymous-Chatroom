package chat.anonymous.app.controller;

import chat.anonymous.app.dto.SessionInitRequest;
import chat.anonymous.app.dto.SessionInitResponse;
import chat.anonymous.app.service.RateLimiterService;
import chat.anonymous.app.service.SessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/session")
public class SessionController {

    private static final Logger logger = LoggerFactory.getLogger(SessionController.class);

    @Autowired
    private SessionService sessionService;

    @Autowired
    private RateLimiterService rateLimiterService;

    @PostMapping("/init")
    public ResponseEntity<?> initSession(@RequestBody SessionInitRequest request) {
        if (request.getFingerprintHash() == null || request.getFingerprintHash().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }

        String secureFingerprintHash = sessionService.secureFingerprintHash(request.getFingerprintHash());
        logger.info("[SESSION INIT] fingerprint={}", secureFingerprintHash);

        // Rate limit: max 2 session initialization requests per minute per fingerprint.
        if (!rateLimiterService.isAllowed(secureFingerprintHash, "session_init", 2.0 / 60.0, 2)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("status", "error", "message", "Session initialization rate limit exceeded."));
        }
        
        String token = sessionService.initializeSession(request.getFingerprintHash());
        return ResponseEntity.ok(new SessionInitResponse(token, secureFingerprintHash));
    }
}
