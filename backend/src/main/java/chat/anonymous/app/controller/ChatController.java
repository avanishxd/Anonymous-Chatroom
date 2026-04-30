package chat.anonymous.app.controller;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.service.ChatService;
import chat.anonymous.app.service.RateLimiterService;
import chat.anonymous.app.service.ReputationEngineService;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

import java.util.UUID;

@Controller
public class ChatController {

    private final ChatService chatService;
    private final RateLimiterService rateLimiterService;
    private final ReputationEngineService reputationEngineService;

    public ChatController(ChatService chatService,
                          RateLimiterService rateLimiterService,
                          ReputationEngineService reputationEngineService) {
        this.chatService = chatService;
        this.rateLimiterService = rateLimiterService;
        this.reputationEngineService = reputationEngineService;
    }

    @MessageMapping("/chat/{roomId}/sendMessage")
    @SendTo("/topic/room/{roomId}")
    public ChatMessage sendMessage(@DestinationVariable String roomId,
                                   @Payload ChatMessage chatMessage,
                                   SimpMessageHeaderAccessor headerAccessor) {
        String fingerprintHash = resolveFingerprintHash(headerAccessor);

        // Rate limit: max 5 chat messages per second per fingerprint.
        if (!rateLimiterService.isAllowed(fingerprintHash, "chat_message", 5.0, 5)) {
            throw new MessageDeliveryException("Chat message rate limit exceeded");
        }

        // Mute enforcement: reject message if user is currently muted.
        if (reputationEngineService.isUserMuted(fingerprintHash)) {
            throw new MessageDeliveryException("You are temporarily muted");
        }

        // Disconnect enforcement: reject if trust score is critically low.
        if (reputationEngineService.shouldDisconnect(fingerprintHash)) {
            throw new MessageDeliveryException("Session terminated due to low trust score");
        }

        chatMessage.setSender(fingerprintHash);
        chatMessage.setRoomId(roomId);
        chatMessage.setTimestamp(System.currentTimeMillis());
        if (chatMessage.getId() == null || chatMessage.getId().isBlank()) {
            chatMessage.setId(UUID.randomUUID().toString());
        }

        chatService.storeMessage(chatMessage);

        return chatMessage;
    }

    @MessageMapping("/chat/{roomId}/addUser")
    @SendTo("/topic/room/{roomId}")
    public ChatMessage addUser(@DestinationVariable String roomId,
                               @Payload ChatMessage chatMessage,
                               SimpMessageHeaderAccessor headerAccessor) {
        String fingerprintHash = resolveFingerprintHash(headerAccessor);

        chatMessage.setSender(fingerprintHash);
        chatMessage.setRoomId(roomId);
        chatMessage.setType(ChatMessage.MessageType.JOIN);
        chatMessage.setTimestamp(System.currentTimeMillis());

        chatService.storeMessage(chatMessage);

        return chatMessage;
    }

    private String resolveFingerprintHash(SimpMessageHeaderAccessor headerAccessor) {
        if (headerAccessor.getSessionAttributes() == null) {
            throw new MessageDeliveryException("Unauthorized websocket session");
        }
        String fingerprintHash = (String) headerAccessor.getSessionAttributes().get("fingerprintHash");
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            throw new MessageDeliveryException("Unauthorized websocket session");
        }
        return fingerprintHash;
    }
}
