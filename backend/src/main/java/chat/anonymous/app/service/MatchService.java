package chat.anonymous.app.service;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.RapidDisconnectEvent;
import chat.anonymous.app.event.UserConnectedEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.async.DeferredResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
public class MatchService {

    private static final Logger logger = LoggerFactory.getLogger(MatchService.class);

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RedisMessageListenerContainer redisMessageListenerContainer;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private ReputationEngineService reputationEngineService;

    @Autowired
    private SimpMessagingTemplate messagingTemplate;

    // We still keep local DeferredResults because HTTP long-polling holds a thread on this specific server instance
    private final Map<String, DeferredResult<MatchResponse>> pendingRequests = new ConcurrentHashMap<>();

    private static final String QUEUE_PREFIX = "queue:interest:";
    private static final String INTEREST_REGISTRY_KEY = "queue:interest:registry";
    private static final String ROOM_KEY_PREFIX = "room:";
    private static final String PRESENCE_KEY_PREFIX = "presence:";
    private static final String MATCH_TIME_PREFIX = "match_time:";
    private static final String SESSION_NAME_PREFIX = "session_name:";
    private static final String ROOM_CLOSED_PREFIX = "room_closed:";
    private static final String PENDING_PRESENCE_VALUE = "pending";
    private static final long PENDING_PRESENCE_TTL_SECONDS = 45L;
    private static final long RAPID_DISCONNECT_THRESHOLD_MS = 30_000L;
    private static final String MATCH_CHANNEL = "match_events";
    private static final int BLOCK_POP_TIMEOUT_SECONDS = 5;
    private static final int SECOND_USER_WAIT_SECONDS = 3;
    private final ExecutorService matchmakingWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "redis-matchmaking-worker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean workerRunning = true;

    @Value("${app.session.timeout-minutes:30}")
    private long sessionTimeoutMinutes;

    @PostConstruct
    public void init() {
        redisMessageListenerContainer.addMessageListener(new MessageListener() {
            @Override
            public void onMessage(Message message, byte[] pattern) {
                try {
                    String body = new String(message.getBody());
                    MatchEvent event = objectMapper.readValue(body, MatchEvent.class);
                    // If we hold the long-poll connection for either user, resolve it
                    resolveMatch(event.user1, new MatchResponse(true, event.roomId, "Match found! Connecting..."));
                    resolveMatch(event.user2, new MatchResponse(true, event.roomId, "Match found! Connecting..."));
                } catch (Exception e) {
                    logger.error("Failed to process match event", e);
                }
            }
        }, new ChannelTopic(MATCH_CHANNEL));

        matchmakingWorker.submit(this::runBlockingMatchConsumer);
    }

    @PreDestroy
    public void shutdown() {
        workerRunning = false;
        matchmakingWorker.shutdownNow();
    }

    public static class QueueEntry {
        public String fingerprint;
        public int trustScore;
        public long timestamp;

        public QueueEntry() {}

        public QueueEntry(String fingerprint, int trustScore, long timestamp) {
            this.fingerprint = fingerprint;
            this.trustScore = trustScore;
            this.timestamp = timestamp;
        }
    }

    public static class MatchEvent {
        public String user1;
        public String user2;
        public String roomId;
        public MatchEvent(){}
        public MatchEvent(String u1, String u2, String r) {
            this.user1 = u1; this.user2 = u2; this.roomId = r;
        }
    }

    private static class MatchResult {
        public final QueueEntry candidate;
        public final List<String> deferredJson;
        public MatchResult(QueueEntry candidate, List<String> deferredJson) {
            this.candidate = candidate;
            this.deferredJson = deferredJson;
        }
    }

    public void findMatch(MatchRequest request, DeferredResult<MatchResponse> deferredResult) {
        String interest = request.getInterest() != null ? request.getInterest().toLowerCase() : "general";
        String fingerprint = request.getFingerprint();

        if (!reservePresence(fingerprint)) {
            deferredResult.setResult(new MatchResponse(false, null,
                    "BLOCKED: You already have an active session. Please close other tabs or leave the current chat."));
            return;
        }

        pendingRequests.put(fingerprint, deferredResult);

        // Push to Redis Queue
        try {
            int trustScore = reputationEngineService.getTrustScore(fingerprint);
            QueueEntry entry = new QueueEntry(fingerprint, trustScore, System.currentTimeMillis());
            String jsonEntry = objectMapper.writeValueAsString(entry);
            String queueKey = getQueueKey(interest);
            redisTemplate.opsForSet().add(INTEREST_REGISTRY_KEY, interest);
            // LPUSH + BRPOP keeps FIFO semantics for waiting users.
            redisTemplate.opsForList().leftPush(queueKey, jsonEntry);
            logger.info("[REDIS QUEUE] Added {} to {} with trustScore={}", fingerprint, interest, trustScore);
        } catch (JsonProcessingException e) {
            logger.error("Failed to serialize queue entry", e);
            deferredResult.setResult(new MatchResponse(false, null, "Internal server error during matchmaking."));
            releasePresence(fingerprint);
            pendingRequests.remove(fingerprint);
            return;
        }

        // Handle timeouts/cancellations
        deferredResult.onTimeout(() -> {
            releasePresence(fingerprint);
            pendingRequests.remove(fingerprint);
            deferredResult.setResult(new MatchResponse(false, null, "No match found. Please try again."));
        });
        
        deferredResult.onCompletion(() -> {
            pendingRequests.remove(fingerprint);
        });
    }

    private void runBlockingMatchConsumer() {
        while (workerRunning && !Thread.currentThread().isInterrupted()) {
            try {
                Set<String> interests = redisTemplate.opsForSet().members(INTEREST_REGISTRY_KEY);
                if (interests == null || interests.isEmpty()) {
                    TimeUnit.SECONDS.sleep(1);
                    continue;
                }

                List<byte[]> queueKeyBytes = new ArrayList<>();
                for (String interest : interests) {
                    queueKeyBytes.add(getQueueKey(interest).getBytes(StandardCharsets.UTF_8));
                }

                List<byte[]> keyAndUser = redisTemplate.execute((RedisCallback<List<byte[]>>) connection -> connection.bRPop(
                        BLOCK_POP_TIMEOUT_SECONDS,
                        queueKeyBytes.toArray(new byte[0][])
                ));

                if (keyAndUser == null || keyAndUser.size() < 2) {
                    continue;
                }

                String queueKey = new String(keyAndUser.get(0), StandardCharsets.UTF_8);
                String user1Json = new String(keyAndUser.get(1), StandardCharsets.UTF_8);
                matchUsersFromQueue(queueKey, user1Json);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                logger.info("Matchmaking worker interrupted, shutting down.");
            } catch (Exception e) {
                logger.error("Error in blocking matchmaking consumer", e);
            }
        }
    }

    private void matchUsersFromQueue(String queueKey, String user1Json) {
        QueueEntry entry1 = null;
        MatchResult result = null;
        try {
            entry1 = objectMapper.readValue(user1Json, QueueEntry.class);
            Long queueSize = redisTemplate.opsForList().size(queueKey);
            logger.info("[MATCH ATTEMPT] queue={} size={} user1={}", queueKey, queueSize, entry1.fingerprint);

            result = popCompatibleCandidate(queueKey, entry1);
            QueueEntry entry2 = result.candidate;

            if (entry2 == null) {
                logger.info("[MATCH FAIL] No compatible partner found for {}, requeueing user1", entry1.fingerprint);
                redisTemplate.opsForList().rightPush(queueKey, user1Json);
                return;
            }

            logger.info("[MATCH SUCCESS] {} <-> {}", entry1.fingerprint, entry2.fingerprint);

            // Create match
            String roomId = UUID.randomUUID().toString();
            String roomPayload = objectMapper.writeValueAsString(List.of(entry1.fingerprint, entry2.fingerprint));
            redisTemplate.opsForValue().set(ROOM_KEY_PREFIX + roomId, roomPayload, sessionTimeoutMinutes, TimeUnit.MINUTES);

            // Publish match event
            MatchEvent event = new MatchEvent(entry1.fingerprint, entry2.fingerprint, roomId);
            redisTemplate.convertAndSend(MATCH_CHANNEL, objectMapper.writeValueAsString(event));

            markMatched(entry1.fingerprint, roomId);
            markMatched(entry2.fingerprint, roomId);

            eventPublisher.publishEvent(new UserConnectedEvent(roomId, entry1.fingerprint, System.currentTimeMillis()));
            eventPublisher.publishEvent(new UserConnectedEvent(roomId, entry2.fingerprint, System.currentTimeMillis()));

        } catch (Exception e) {
            logger.error("[MATCH ERROR] Critical failure in match flow, attempting emergency requeue", e);
            // Requeue user1
            if (user1Json != null) {
                redisTemplate.opsForList().rightPush(queueKey, user1Json);
            }
            // Requeue candidate (user2) if it was popped but match failed
            if (result != null && result.candidate != null) {
                try {
                    redisTemplate.opsForList().rightPush(queueKey, objectMapper.writeValueAsString(result.candidate));
                } catch (Exception ex) {
                    logger.error("Failed to requeue candidate after error", ex);
                }
            }
        } finally {
            // ALWAYS requeue non-matched candidates that were pulled during this attempt
            if (result != null && result.deferredJson != null && !result.deferredJson.isEmpty()) {
                requeueDeferred(queueKey, result.deferredJson);
            }
        }
    }

    private MatchResult popCompatibleCandidate(String queueKey, QueueEntry entry1) {
        final int maxAttempts = 5;
        ReputationEngineService.TrustBucket bucket1 = reputationEngineService.bucketFor(entry1.trustScore);
        boolean shadowBanned = bucket1 == ReputationEngineService.TrustBucket.LOW;

        List<String> deferredCandidates = new ArrayList<>();
        QueueEntry bestCandidate = null;
        String bestCandidateJson = null;
        double bestScore = -1;

        try {
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                String user2Json = redisTemplate.opsForList().rightPop(queueKey, SECOND_USER_WAIT_SECONDS, TimeUnit.SECONDS);
                if (user2Json == null) break;

                QueueEntry candidate = objectMapper.readValue(user2Json, QueueEntry.class);

                // Prevent self-matching
                if (candidate.fingerprint.equals(entry1.fingerprint)) {
                    logger.debug("[MATCH CHECK] Skipping self-match fingerprint={}", candidate.fingerprint);
                    continue; 
                }

                ReputationEngineService.TrustBucket bucket2 = reputationEngineService.bucketFor(candidate.trustScore);
                logger.debug("[MATCH CHECK] user1={} vs candidate={} buckets={}|{}", 
                    entry1.fingerprint, candidate.fingerprint, bucket1, bucket2);

                // Shadow ban rules
                if ((shadowBanned || bucket2 == ReputationEngineService.TrustBucket.LOW) && bucket1 != bucket2) {
                    deferredCandidates.add(user2Json);
                    continue;
                }

                // Normal matching rules
                if (!isBucketCompatible(bucket1, bucket2)) {
                    deferredCandidates.add(user2Json);
                    continue;
                }

                double score = computeMatchScore(entry1, candidate);
                if (score > bestScore) {
                    if (bestCandidateJson != null) {
                        deferredCandidates.add(bestCandidateJson);
                    }
                    bestCandidate = candidate;
                    bestCandidateJson = user2Json;
                    bestScore = score;
                } else {
                    deferredCandidates.add(user2Json);
                }
            }
        } catch (Exception ex) {
            logger.error("Error evaluating candidates", ex);
        }

        return new MatchResult(bestCandidate, deferredCandidates);
    }

    /**
     * Same bucket always compatible; adjacent buckets (LOW↔MEDIUM, MEDIUM↔HIGH) accepted as fallback.
     */
    private boolean isBucketCompatible(ReputationEngineService.TrustBucket b1, ReputationEngineService.TrustBucket b2) {
        if (b1 == b2) return true;
        return Math.abs(b1.ordinal() - b2.ordinal()) <= 1;
    }

    /**
     * MatchScore = 0.5 * interestSimilarity + 0.3 * trustSimilarity + 0.2 * latencyScore
     * interestSimilarity is always 1.0 (same queue = same interest).
     */
    private double computeMatchScore(QueueEntry entry1, QueueEntry candidate) {
        double trustSimilarity = 1.0 - (Math.abs(entry1.trustScore - candidate.trustScore) / 100.0);
        long waitTimeMs = System.currentTimeMillis() - candidate.timestamp;
        double latencyScore = Math.min(waitTimeMs / 30_000.0, 1.0);
        return 0.5 + 0.3 * trustSimilarity + 0.2 * latencyScore;
    }

    private void requeueDeferred(String queueKey, List<String> deferredCandidates) {
        for (String candidate : deferredCandidates) {
            redisTemplate.opsForList().rightPush(queueKey, candidate);
        }
    }

    private String getQueueKey(String interest) {
        return QUEUE_PREFIX + interest;
    }

    private void resolveMatch(String fingerprint, MatchResponse response) {
        DeferredResult<MatchResponse> result = pendingRequests.remove(fingerprint);
        if (result != null && !result.isSetOrExpired()) {
            result.setResult(response);
        }
    }

    /**
     * Server-authoritative leave: broadcasts PARTNER_LEFT BEFORE cleaning up Redis.
     * Uses an atomic room_closed flag to prevent duplicate events.
     */
    public void leaveSession(String fingerprint) {
        String roomId = getPresenceValue(fingerprint);
        if (roomId != null && !PENDING_PRESENCE_VALUE.equals(roomId)) {
            long now = System.currentTimeMillis();

            // Detect rapid disconnect: user left within 30 seconds of being matched.
            String matchTimeRaw = redisTemplate.opsForValue().get(MATCH_TIME_PREFIX + fingerprint);
            if (matchTimeRaw != null) {
                try {
                    long matchedAt = Long.parseLong(matchTimeRaw);
                    if (now - matchedAt < RAPID_DISCONNECT_THRESHOLD_MS) {
                        eventPublisher.publishEvent(
                                new RapidDisconnectEvent(roomId, fingerprint, matchedAt, now));
                    }
                } catch (NumberFormatException ignored) { }
            }

            // Broadcast PARTNER_LEFT BEFORE cleanup — atomic guard prevents duplicates
            broadcastPartnerLeft(fingerprint, roomId);

            eventPublisher.publishEvent(new ChatEndedEvent(roomId, fingerprint, "user_left", now));
            redisTemplate.delete(ROOM_KEY_PREFIX + roomId);
        }
        releasePresence(fingerprint);
        redisTemplate.delete(SESSION_NAME_PREFIX + fingerprint);
        pendingRequests.remove(fingerprint);
    }

    /**
     * Broadcasts a PARTNER_LEFT event to the room BEFORE any Redis cleanup.
     * Uses room_closed:{roomId} with setIfAbsent as an atomic lock:
     *   - If this is the FIRST leave for this room → broadcast and set flag
     *   - If flag already exists → another leave already broadcasted → skip
     *
     * This handles:
     *   - Both users clicking Leave simultaneously
     *   - Manual leave followed by WebSocket disconnect event
     *   - Tab close / network drop (called from WebSocketDisconnectListener)
     */
    public void broadcastPartnerLeft(String fingerprint, String roomId) {
        // Atomic guard: only the first caller broadcasts
        Boolean isFirst = redisTemplate.opsForValue().setIfAbsent(
                ROOM_CLOSED_PREFIX + roomId, fingerprint, 60, TimeUnit.SECONDS);

        if (!Boolean.TRUE.equals(isFirst)) {
            logger.info("[LEAVE] Room {} already closed, skipping duplicate broadcast for {}", roomId, fingerprint);
            return;
        }

        // Look up display name
        String displayName = null;
        try {
            displayName = redisTemplate.opsForValue().get(SESSION_NAME_PREFIX + fingerprint);
        } catch (Exception ignored) { }

        String leaveContent = (displayName != null && !displayName.isBlank())
                ? displayName + " has left the chat"
                : "Your chat partner has left";

        ChatMessage leaveMessage = ChatMessage.builder()
                .type(ChatMessage.MessageType.PARTNER_LEFT)
                .sender(fingerprint)
                .senderName(displayName)
                .roomId(roomId)
                .content(leaveContent)
                .timestamp(System.currentTimeMillis())
                .build();

        messagingTemplate.convertAndSend("/topic/room/" + roomId, leaveMessage);
        logger.info("[LEAVE] User {} left room {}. Broadcasting PARTNER_LEFT (name={})", fingerprint, roomId, displayName);
    }

    public boolean isActive(String fingerprint) {
        String presence = getPresenceValue(fingerprint);
        return presence != null && !PENDING_PRESENCE_VALUE.equals(presence);
    }

    public String getSessionId(String fingerprint) {
        String presence = getPresenceValue(fingerprint);
        return (presence == null || PENDING_PRESENCE_VALUE.equals(presence)) ? null : presence;
    }

    private boolean reservePresence(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return false;
        }
        Boolean reserved = redisTemplate.opsForValue().setIfAbsent(
                getPresenceKey(fingerprintHash),
                PENDING_PRESENCE_VALUE,
                PENDING_PRESENCE_TTL_SECONDS,
                TimeUnit.SECONDS
        );
        return Boolean.TRUE.equals(reserved);
    }

    private void markMatched(String fingerprintHash, String roomId) {
        redisTemplate.opsForValue().set(
                getPresenceKey(fingerprintHash),
                roomId,
                sessionTimeoutMinutes,
                TimeUnit.MINUTES
        );
        // Store match timestamp for rapid-disconnect detection.
        redisTemplate.opsForValue().set(
                MATCH_TIME_PREFIX + fingerprintHash,
                Long.toString(System.currentTimeMillis()),
                sessionTimeoutMinutes,
                TimeUnit.MINUTES
        );
    }

    private void releasePresence(String fingerprintHash) {
        redisTemplate.delete(getPresenceKey(fingerprintHash));
        redisTemplate.delete(MATCH_TIME_PREFIX + fingerprintHash);
    }

    private String getPresenceValue(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return null;
        }
        return redisTemplate.opsForValue().get(getPresenceKey(fingerprintHash));
    }

    private String getPresenceKey(String fingerprintHash) {
        return PRESENCE_KEY_PREFIX + fingerprintHash;
    }
}
