package chat.anonymous.app.listener;

import chat.anonymous.app.service.MatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.util.Map;

/**
 * Listens for WebSocket session disconnect events (tab close, network loss, etc.).
 * Delegates to MatchService.broadcastPartnerLeft() which uses an atomic Redis guard
 * to prevent duplicate events if manual /api/leave already fired.
 */
@Component
public class WebSocketDisconnectListener {

    private static final Logger logger = LoggerFactory.getLogger(WebSocketDisconnectListener.class);
    private static final String PRESENCE_KEY_PREFIX = "presence:";

    private final MatchService matchService;
    private final StringRedisTemplate redisTemplate;

    public WebSocketDisconnectListener(MatchService matchService,
                                        StringRedisTemplate redisTemplate) {
        this.matchService = matchService;
        this.redisTemplate = redisTemplate;
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Map<String, Object> sessionAttributes = accessor.getSessionAttributes();

        if (sessionAttributes == null) {
            return;
        }

        String fingerprintHash = (String) sessionAttributes.get("fingerprintHash");
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }

        logger.info("[WS-DISCONNECT] User disconnected: fingerprint={}", fingerprintHash);

        // Look up the room this user was in
        String roomId = null;
        try {
            String presenceValue = redisTemplate.opsForValue().get(PRESENCE_KEY_PREFIX + fingerprintHash);
            if (presenceValue != null && !"pending".equals(presenceValue)) {
                roomId = presenceValue;
            }
        } catch (Exception e) {
            logger.error("[WS-DISCONNECT] Failed to look up presence for {}", fingerprintHash, e);
            return;
        }

        if (roomId == null) {
            logger.debug("[WS-DISCONNECT] No active room found for {} (may have been cleaned up by /api/leave)", fingerprintHash);
            return;
        }

        // Delegate to the same broadcastPartnerLeft used by /api/leave.
        // The atomic room_closed guard inside prevents duplicate events.
        logger.info("[WS-DISCONNECT] Triggering PARTNER_LEFT for room={} user={}", roomId, fingerprintHash);
        matchService.broadcastPartnerLeft(fingerprintHash, roomId);
    }
}
