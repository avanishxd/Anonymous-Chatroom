package chat.anonymous.app.controller;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.service.MatchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class MatchController {

    @Autowired
    private MatchService matchService;

    @PostMapping("/match")
    public DeferredResult<MatchResponse> match(@RequestBody MatchRequest request) {
        // Set timeout to 30 seconds
        DeferredResult<MatchResponse> deferredResult = new DeferredResult<>(30000L);
        matchService.findMatch(request, deferredResult);
        return deferredResult;
    }

    @PostMapping("/leave")
    public ResponseEntity<Map<String, String>> leaveSession(@RequestBody Map<String, String> request) {
        String fingerprint = request.get("fingerprint");
        if (fingerprint != null && !fingerprint.isEmpty()) {
            matchService.leaveSession(fingerprint);
            return ResponseEntity.ok(Map.of("status", "success", "message", "Session ended"));
        }
        return ResponseEntity.badRequest().body(Map.of("status", "error", "message", "Fingerprint required"));
    }

    @GetMapping("/status/{fingerprint}")
    public ResponseEntity<Map<String, Object>> checkStatus(@PathVariable String fingerprint) {
        boolean isActive = matchService.isActive(fingerprint);
        String sessionId = matchService.getSessionId(fingerprint);
        return ResponseEntity.ok(Map.of(
                "active", isActive,
                "sessionId", sessionId != null ? sessionId : ""));
    }
}
