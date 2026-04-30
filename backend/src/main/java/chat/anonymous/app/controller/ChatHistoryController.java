package chat.anonymous.app.controller;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.service.ChatService;
import chat.anonymous.app.service.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/chat")
public class ChatHistoryController {

    @Autowired
    private ChatService chatService;

    @Autowired
    private SessionService sessionService;

    /**
     * Fetch the recent chat history for a room.
     * Only authenticated users with a valid session token can access this.
     */
    @GetMapping("/history/{roomId}")
    public ResponseEntity<?> getChatHistory(
            @PathVariable String roomId,
            @RequestHeader("X-Session-Token") String sessionToken) {

        // Validate the session token
        if (!sessionService.isValidSession(sessionToken)) {
            return ResponseEntity.status(401)
                    .body("{\"error\": \"Invalid or expired session token\"}");
        }

        List<ChatMessage> history = chatService.getChatHistory(roomId);
        return ResponseEntity.ok(history);
    }
}
