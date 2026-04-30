package chat.anonymous.app.service;

import chat.anonymous.app.dto.ChatMessage.MessageType;
import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.MessageSentEvent;
import chat.anonymous.app.event.UserConnectedEvent;
import chat.anonymous.app.event.UserReportedEvent;
import chat.anonymous.app.dto.ChatMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.concurrent.TimeUnit;

@Service
public class ChatService {

    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);
    private static final String CHAT_KEY_PREFIX = "chat:";
    private static final long MESSAGE_TTL_MINUTES = 10;
    private static final String MESSAGE_RATE_KEY = "metrics:chat:messages:timestamps";
    private static final long MESSAGE_RATE_WINDOW_MILLIS = 60_000L;
    private static final long MESSAGE_RATE_TTL_SECONDS = 120L;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private MeterRegistry meterRegistry;

    private Counter messageCounter;

    @PostConstruct
    public void initMetrics() {
        this.messageCounter = Counter.builder("chat.messages.sent.total")
                .description("Total number of chat messages sent")
                .register(meterRegistry);

        Gauge.builder("chat.messages.rate.per.second", this, ChatService::getRecentMessageRatePerSecond)
                .description("Average chat message rate per second over the last minute")
                .register(meterRegistry);
    }

    /**
     * Store a chat message in Redis with a 10-minute TTL.
     * Messages are appended to a Redis List keyed by "chat:{roomId}".
     * The TTL is refreshed on every new message so the window slides forward.
     */
    public void storeMessage(ChatMessage message) {
        String key = CHAT_KEY_PREFIX + message.getRoomId();
        try {
            String json = objectMapper.writeValueAsString(message);
            redisTemplate.opsForList().rightPush(key, json);
            // Refresh the TTL on every new message (sliding window)
            redisTemplate.expire(key, MESSAGE_TTL_MINUTES, TimeUnit.MINUTES);
            logger.debug("Stored message in room {}: {}", message.getRoomId(), json);

            if (message.getType() == MessageType.CHAT) {
                if (messageCounter != null) {
                    messageCounter.increment();
                }
                long now = System.currentTimeMillis();
                String eventId = (message.getId() != null ? message.getId() : UUID.randomUUID().toString()) + ":" + now;
                redisTemplate.opsForZSet().add(MESSAGE_RATE_KEY, eventId, now);
                redisTemplate.opsForZSet().removeRangeByScore(MESSAGE_RATE_KEY, 0, now - MESSAGE_RATE_WINDOW_MILLIS);
                redisTemplate.expire(MESSAGE_RATE_KEY, MESSAGE_RATE_TTL_SECONDS, TimeUnit.SECONDS);
                eventPublisher.publishEvent(new MessageSentEvent(
                        message.getRoomId(),
                        message,
                        System.currentTimeMillis()));
            } else if (message.getType() == MessageType.JOIN) {
                eventPublisher.publishEvent(new UserConnectedEvent(
                        message.getRoomId(),
                        message.getSender(),
                        System.currentTimeMillis()));
            }
        } catch (JsonProcessingException e) {
            logger.error("Failed to serialize chat message for room {}", message.getRoomId(), e);
        }
    }

    /**
     * Retrieve the recent chat history for a room from Redis.
     * Returns all messages still within the 10-minute TTL window.
     */
    public List<ChatMessage> getChatHistory(String roomId) {
        String key = CHAT_KEY_PREFIX + roomId;
        List<String> rawMessages = redisTemplate.opsForList().range(key, 0, -1);

        if (rawMessages == null || rawMessages.isEmpty()) {
            return Collections.emptyList();
        }

        List<ChatMessage> messages = new ArrayList<>();
        for (String json : rawMessages) {
            try {
                ChatMessage message = objectMapper.readValue(json, ChatMessage.class);
                messages.add(message);
            } catch (JsonProcessingException e) {
                logger.error("Failed to deserialize chat message in room {}", roomId, e);
            }
        }
        return messages;
    }

    /**
     * Returns up to {@code limit} previous CHAT message contents for contextual AI analysis.
     * The current messageId (if supplied) is excluded.
     */
    public List<String> getRecentContextMessages(String roomId, String currentMessageId, int limit) {
        if (limit <= 0) {
            return Collections.emptyList();
        }
        List<ChatMessage> history = getChatHistory(roomId);
        if (history.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> contents = history.stream()
                .filter(msg -> msg.getType() == MessageType.CHAT)
                .filter(msg -> currentMessageId == null || !currentMessageId.equals(msg.getId()))
                .map(ChatMessage::getContent)
                .filter(c -> c != null && !c.isBlank())
                .collect(Collectors.toList());

        if (contents.size() <= limit) {
            return contents;
        }
        return contents.subList(contents.size() - limit, contents.size());
    }

    /**
     * Clear chat history for a room (e.g., when both users leave).
     */
    public void clearChatHistory(String roomId) {
        String key = CHAT_KEY_PREFIX + roomId;
        redisTemplate.delete(key);
        logger.info("Cleared chat history for room {}", roomId);
        eventPublisher.publishEvent(new ChatEndedEvent(roomId, null, "history_cleared", System.currentTimeMillis()));
    }

    public void publishUserReportedEvent(String roomId, String reporterFingerprint, String reportedFingerprint, String reason) {
        eventPublisher.publishEvent(new UserReportedEvent(
                roomId,
                reporterFingerprint,
                reportedFingerprint,
                reason,
                System.currentTimeMillis()));
    }

    private double getRecentMessageRatePerSecond() {
        try {
            long now = System.currentTimeMillis();
            redisTemplate.opsForZSet().removeRangeByScore(MESSAGE_RATE_KEY, 0, now - MESSAGE_RATE_WINDOW_MILLIS);
            Long count = redisTemplate.opsForZSet().zCard(MESSAGE_RATE_KEY);
            return count == null ? 0.0d : count / (MESSAGE_RATE_WINDOW_MILLIS / 1000.0d);
        } catch (Exception ex) {
            logger.debug("Failed to calculate recent message rate", ex);
            return 0.0d;
        }
    }
}
