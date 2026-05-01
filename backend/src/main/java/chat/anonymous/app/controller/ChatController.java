package chat.anonymous.app.controller;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.service.ChatService;
import chat.anonymous.app.service.RateLimiterService;
import chat.anonymous.app.service.ReputationEngineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Controller
public class ChatController {

    private static final Logger logger = LoggerFactory.getLogger(ChatController.class);
    private static final String SESSION_NAME_PREFIX = "session_name:";

    private final ChatService chatService;
    private final RateLimiterService rateLimiterService;
    private final ReputationEngineService reputationEngineService;
    private final SimpMessagingTemplate messagingTemplate;
    private final StringRedisTemplate redisTemplate;

    /**
     * Holds the first JOIN message per room until the second user arrives.
     * This ensures both users see JOIN notifications simultaneously.
     */
    private final ConcurrentHashMap<String, ChatMessage> pendingJoins = new ConcurrentHashMap<>();

    /**
     * Tracks rooms where at least one second user has ever connected.
     * Prevents the solo-join timeout from firing if a second user joined and
     * then quickly disconnected (Cloudflare/WebSocket instability false positive).
     */
    private final Set<String> roomsWithSecondUser = ConcurrentHashMap.newKeySet();

    private final ScheduledExecutorService joinTimeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "join-timeout-scheduler");
        t.setDaemon(true);
        return t;
    });

    public ChatController(ChatService chatService,
                          RateLimiterService rateLimiterService,
                          ReputationEngineService reputationEngineService,
                          SimpMessagingTemplate messagingTemplate,
                          StringRedisTemplate redisTemplate) {
        this.chatService = chatService;
        this.rateLimiterService = rateLimiterService;
        this.reputationEngineService = reputationEngineService;
        this.messagingTemplate = messagingTemplate;
        this.redisTemplate = redisTemplate;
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
        chatMessage.setSenderName(lookupDisplayName(fingerprintHash));
        chatMessage.setRoomId(roomId);
        chatMessage.setTimestamp(System.currentTimeMillis());
        if (chatMessage.getId() == null || chatMessage.getId().isBlank()) {
            chatMessage.setId(UUID.randomUUID().toString());
        }

        chatService.storeMessage(chatMessage);

        return chatMessage;
    }

    /**
     * Synchronized join: holds the first user's JOIN until the second user arrives,
     * then broadcasts both JOINs simultaneously so both users see each other join
     * at the same time. A 10-second timeout ensures the first JOIN is released
     * even if the partner never connects.
     */
    @MessageMapping("/chat/{roomId}/addUser")
    public void addUser(@DestinationVariable String roomId,
                        @Payload ChatMessage chatMessage,
                        SimpMessageHeaderAccessor headerAccessor) {
        String fingerprintHash = resolveFingerprintHash(headerAccessor);

        chatMessage.setSender(fingerprintHash);
        chatMessage.setSenderName(lookupDisplayName(fingerprintHash));
        chatMessage.setRoomId(roomId);
        chatMessage.setType(ChatMessage.MessageType.JOIN);
        chatMessage.setTimestamp(System.currentTimeMillis());

        chatService.storeMessage(chatMessage);

        // Attempt to claim the "first joiner" slot for this room.
        ChatMessage firstJoin = pendingJoins.putIfAbsent(roomId, chatMessage);

        if (firstJoin == null) {
            // We ARE the first joiner — schedule a timeout fallback.
            logger.info("[JOIN] First user joined room={} user={}, waiting for partner", roomId, fingerprintHash);
            joinTimeoutScheduler.schedule(() -> {
                // Only fire the solo-join timeout if a second user NEVER connected.
                // This prevents a false-positive broadcast when the second user briefly
                // connected and then disconnected (e.g. Cloudflare WS instability).
                if (roomsWithSecondUser.contains(roomId)) {
                    logger.info("[JOIN] Timeout skipped — second user had connected at least once in room={}", roomId);
                    pendingJoins.remove(roomId); // clean up stale entry
                    return;
                }
                ChatMessage expired = pendingJoins.remove(roomId);
                if (expired != null) {
                    logger.info("[JOIN] Timeout — broadcasting solo join for room={} (no second user ever connected)", roomId);
                    messagingTemplate.convertAndSend("/topic/room/" + roomId, expired);
                }
            }, 10, TimeUnit.SECONDS);
        } else {
            // We are the second joiner — mark that a second user connected for this room.
            roomsWithSecondUser.add(roomId);
            pendingJoins.remove(roomId);
            logger.info("[JOIN] Second user joined room={} user={}, broadcasting both JOINs", roomId, fingerprintHash);
            messagingTemplate.convertAndSend("/topic/room/" + roomId, firstJoin);
            messagingTemplate.convertAndSend("/topic/room/" + roomId, chatMessage);
        }
    }

    /**
     * Look up display name from Redis. Returns null if not set.
     */
    private String lookupDisplayName(String fingerprintHash) {
        try {
            return redisTemplate.opsForValue().get(SESSION_NAME_PREFIX + fingerprintHash);
        } catch (Exception e) {
            logger.debug("Failed to lookup display name for {}", fingerprintHash);
            return null;
        }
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
