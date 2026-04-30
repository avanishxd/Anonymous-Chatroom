package chat.anonymous.app.controller;

import chat.anonymous.app.service.ChatService;
import chat.anonymous.app.service.SessionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ReportController {

    private final ChatService chatService;
    private final SessionService sessionService;

    public ReportController(ChatService chatService, SessionService sessionService) {
        this.chatService = chatService;
        this.sessionService = sessionService;
    }

    @PostMapping("/report")
    public ResponseEntity<Map<String, String>> reportUser(@RequestBody Map<String, String> request) {
        String roomId = request.get("roomId");
        String reporterFingerprint = request.get("reporterFingerprint");
        String reportedFingerprint = request.get("reportedFingerprint");
        String reason = request.getOrDefault("reason", "unspecified");

        if (roomId == null || roomId.isBlank()
                || reporterFingerprint == null || reporterFingerprint.isBlank()
                || reportedFingerprint == null || reportedFingerprint.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("status", "error", "message", "Missing required fields"));
        }

        chatService.publishUserReportedEvent(
                roomId,
                sessionService.secureFingerprintHash(reporterFingerprint),
                sessionService.secureFingerprintHash(reportedFingerprint),
                reason);
        return ResponseEntity.ok(Map.of("status", "success", "message", "Report submitted"));
    }
}
