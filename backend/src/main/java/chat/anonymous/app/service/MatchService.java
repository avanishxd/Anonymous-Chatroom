package chat.anonymous.app.service;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.RapidDisconnectEvent;
import chat.anonymous.app.event.UserConnectedEvent;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
    private static final String USER_STATE_PREFIX = "user:state:";
    private static final String SESSION_ACTIVE_PREFIX = "session:active:";
    private static final String ACTIVE_ROOM_PREFIX = "active:room:";
    private static final String USER_LOCK_PREFIX = "lock:user:";
    private static final String USER_ROOM_PREFIX = "user:room:";
    private static final String MATCH_TIME_PREFIX = "match_time:";
    private static final String SESSION_NAME_PREFIX = "session_name:";
    private static final String ROOM_CLOSED_PREFIX = "room_closed:";
    private static final String MATCH_ROOM_PREFIX = "match:room:";
    private static final String MATCH_PENDING_ROOMS_KEY = "match:pending:rooms";
    private static final String STATE_WAITING = "WAITING";
    private static final String STATE_MATCHED = "MATCHED";
    private static final String STATE_LEFT = "LEFT";
    private static final String MATCH_STATUS_PENDING = "PENDING";
    private static final String MATCH_STATUS_ACTIVE = "ACTIVE";
    private static final long MATCH_ACK_TTL_SECONDS = 60L;
    private static final String PENDING_PRESENCE_VALUE = "pending";
    private static final long PENDING_PRESENCE_TTL_SECONDS = 45L;
    private static final long USER_LOCK_TTL_SECONDS = 10L;
    private static final long RAPID_DISCONNECT_THRESHOLD_MS = 30_000L;
    private static final String MATCH_CHANNEL = "match_events";
    private static final int BLOCK_POP_TIMEOUT_SECONDS = 5;
    private static final int CANDIDATE_SCAN_LIMIT = 5;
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

    public static class MatchRoomState {
        public String user1;
        public String user2;
        public boolean ack1;
        public boolean ack2;
        public String status;
        public long createdAt;

        public MatchRoomState() {}

        public MatchRoomState(String user1, String user2) {
            this.user1 = user1;
            this.user2 = user2;
            this.ack1 = false;
            this.ack2 = false;
            this.status = MATCH_STATUS_PENDING;
            this.createdAt = System.currentTimeMillis();
        }
    }

    public static class MatchRecoveryStatus {
        public final String roomId;
        public final String status;

        public MatchRecoveryStatus(String roomId, String status) {
            this.roomId = roomId;
            this.status = status;
        }
    }

    private static class PoppedCandidate {
        public final QueueEntry entry;
        public final String json;

        public PoppedCandidate(QueueEntry entry, String json) {
            this.entry = entry;
            this.json = json;
        }
    }

    public void findMatch(MatchRequest request, DeferredResult<MatchResponse> deferredResult) {
        String interest = request.getInterest() != null ? request.getInterest().toLowerCase() : "general";
        String fingerprint = request.getFingerprint();

        if (STATE_WAITING.equals(getUserState(fingerprint))) {
            logger.info("[REDIS QUEUE] {} is already WAITING; skipping duplicate enqueue", fingerprint);
            deferredResult.setResult(new MatchResponse(false, null, "Already waiting for match."));
            return;
        }

        if (!reservePresence(fingerprint)) {
            deferredResult.setResult(new MatchResponse(false, null,
                    "BLOCKED: You already have an active session. Please close other tabs or leave the current chat."));
            return;
        }

        setUserState(fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);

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
        } catch (Exception e) {
            logger.error("Failed to serialize queue entry", e);
            deferredResult.setResult(new MatchResponse(false, null, "Internal server error during matchmaking."));
            releasePresence(fingerprint);
            pendingRequests.remove(fingerprint);
            return;
        }

        // Handle timeouts/cancellations
        deferredResult.onTimeout(() -> {
            Map<String, String> timeoutLock = acquireUserLocks(fingerprint, fingerprint);
            try {
                if (!timeoutLock.isEmpty() && !STATE_MATCHED.equals(getUserState(fingerprint))) {
                    releasePresence(fingerprint);
                }
            } finally {
                releaseUserLocks(timeoutLock);
            }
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
                cleanupExpiredPendingMatches();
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
        QueueEntry user1 = null;
        List<PoppedCandidate> poppedCandidates = new ArrayList<>();
        List<PoppedCandidate> selectableCandidates = new ArrayList<>();
        Map<String, String> lockTokens = Map.of();
        String roomId = null;
        PoppedCandidate selected = null;
        boolean matched = false;

        try {
            user1 = objectMapper.readValue(user1Json, QueueEntry.class);
            Long queueSize = redisTemplate.opsForList().size(queueKey);
            logger.info("[MATCH ATTEMPT] queue={} size={} user1={}", queueKey, queueSize, user1.fingerprint);
            logger.info("[MATCH_POP] user pulled from queue {}", user1.fingerprint);

            if (!isWaitingAndSessionActive(user1)) {
                markLeftIfInactive(user1);
                logger.info("[MATCH SKIP] user1={} is no longer active WAITING", user1.fingerprint);
                return;
            }

            poppedCandidates = popCandidateWindow(queueKey);
            selectableCandidates = getDistinctNonSelfCandidates(user1, poppedCandidates);
            if (selectableCandidates.isEmpty()) {
                logger.info("[MATCH WAIT] No candidates for {}, requeueing user1", user1.fingerprint);
                requeueIfWaiting(queueKey, user1, user1Json);
                requeueCandidatesIfWaiting(queueKey, poppedCandidates, null);
                return;
            }

            selected = selectClosestTrustCandidate(user1, selectableCandidates);
            if (selected == null || sameUser(user1, selected.entry)) {
                logger.warn("[MATCH SKIP] Invalid candidate selection for {}", user1.fingerprint);
                logger.info("[MATCH_REJECT] invalid candidate selection for {}", user1.fingerprint);
                requeueIfWaiting(queueKey, user1, user1Json);
                requeueCandidatesIfWaiting(queueKey, poppedCandidates, null);
                return;
            }
            logger.info("[MATCH_SELECTED] candidate chosen user1={} user2={}", user1.fingerprint, selected.entry.fingerprint);

            if (!isWaitingAndSessionActive(user1) || !isWaitingAndSessionActive(selected.entry)) {
                logger.info("[MATCH VALIDATION] session:active missing for {} or {}",
                        user1.fingerprint, selected.entry.fingerprint);
                logger.info("[MATCH_REJECT] session inactive for {} or {}", user1.fingerprint, selected.entry.fingerprint);
                requeueIfWaiting(queueKey, user1, user1Json);
                requeueCandidatesIfWaiting(queueKey, poppedCandidates, null);
                return;
            }

            if (hasActiveRoom(user1.fingerprint) || hasActiveRoom(selected.entry.fingerprint)) {
                logger.info("[MATCH VALIDATION] active:room exists for {} or {}",
                        user1.fingerprint, selected.entry.fingerprint);
                logger.info("[MATCH_REJECT] active room exists for {} or {}", user1.fingerprint, selected.entry.fingerprint);
                requeueForceWaiting(queueKey, user1, user1Json);
                requeueCandidatesForceWaiting(queueKey, poppedCandidates, null);
                return;
            }

            lockTokens = acquireUserLocks(user1.fingerprint, selected.entry.fingerprint);
            if (lockTokens.isEmpty()) {
                logger.info("[MATCH LOCK] Failed to acquire user locks for {} and {}",
                        user1.fingerprint, selected.entry.fingerprint);
                logger.info("[MATCH_REJECT] lock acquisition failed for {} and {}", user1.fingerprint, selected.entry.fingerprint);
                requeueForceWaiting(queueKey, user1, user1Json);
                requeueCandidatesForceWaiting(queueKey, poppedCandidates, null);
                return;
            }

            if (!isWaitingAndSessionActive(user1)
                    || !isWaitingAndSessionActive(selected.entry)
                    || hasActiveRoom(user1.fingerprint)
                    || hasActiveRoom(selected.entry.fingerprint)) {
                logger.info("[MATCH VALIDATION] State changed under lock for {} or {}",
                        user1.fingerprint, selected.entry.fingerprint);
                logger.info("[MATCH_REJECT] state changed under lock for {} or {}", user1.fingerprint, selected.entry.fingerprint);
                requeueIfWaiting(queueKey, user1, user1Json);
                requeueCandidatesIfWaiting(queueKey, poppedCandidates, null);
                return;
            }

            roomId = UUID.randomUUID().toString();
            logger.info("[MATCH SUCCESS] {} <-> {}", user1.fingerprint, selected.entry.fingerprint);

            markMatched(user1.fingerprint, roomId);
            markMatched(selected.entry.fingerprint, roomId);
            savePendingMatchState(roomId, user1.fingerprint, selected.entry.fingerprint);

            String roomPayload = objectMapper.writeValueAsString(List.of(user1.fingerprint, selected.entry.fingerprint));
            redisTemplate.opsForValue().set(ROOM_KEY_PREFIX + roomId, roomPayload, sessionTimeoutMinutes, TimeUnit.MINUTES);

            MatchEvent event = new MatchEvent(user1.fingerprint, selected.entry.fingerprint, roomId);
            redisTemplate.convertAndSend(MATCH_CHANNEL, objectMapper.writeValueAsString(event));

            eventPublisher.publishEvent(new UserConnectedEvent(roomId, user1.fingerprint, System.currentTimeMillis()));
            eventPublisher.publishEvent(new UserConnectedEvent(roomId, selected.entry.fingerprint, System.currentTimeMillis()));

            matched = true;
            requeueCandidatesIfWaiting(queueKey, poppedCandidates, selected);

        } catch (Exception e) {
            logger.error("[MATCH ERROR] Critical failure in match flow, attempting emergency requeue", e);
            if (!matched) {
                if (roomId != null) {
                    cleanupFailedRoom(roomId, user1, selected);
                }
                requeueForceWaiting(queueKey, user1, user1Json);
                requeueCandidatesForceWaiting(queueKey, poppedCandidates, null);
                resetToWaitingIfEligible(user1);
                for (PoppedCandidate candidate : poppedCandidates) {
                    resetToWaitingIfEligible(candidate.entry);
                }
            }
        } finally {
            releaseUserLocks(lockTokens);
        }
    }

    private List<PoppedCandidate> popCandidateWindow(String queueKey) {
        List<PoppedCandidate> candidates = new ArrayList<>();
        for (int attempt = 0; attempt < CANDIDATE_SCAN_LIMIT; attempt++) {
            String candidateJson = redisTemplate.opsForList().rightPop(queueKey);
            if (candidateJson == null) {
                break;
            }

            try {
                QueueEntry candidate = objectMapper.readValue(candidateJson, QueueEntry.class);
                if (candidate.fingerprint == null || candidate.fingerprint.isBlank()) {
                    logger.warn("[MATCH CHECK] Dropping malformed queue entry with missing fingerprint");
                    continue;
                }
                candidates.add(new PoppedCandidate(candidate, candidateJson));
            } catch (Exception ex) {
                logger.error("[MATCH CHECK] Dropping malformed queue entry", ex);
            }
        }

        return candidates;
    }

    private List<PoppedCandidate> getDistinctNonSelfCandidates(QueueEntry user1, List<PoppedCandidate> poppedCandidates) {
        List<PoppedCandidate> candidates = new ArrayList<>();
        Set<String> seenFingerprints = new HashSet<>();
        seenFingerprints.add(user1.fingerprint);
        for (PoppedCandidate candidate : poppedCandidates) {
            if (candidate == null || candidate.entry == null || candidate.entry.fingerprint == null) {
                continue;
            }
            if (!seenFingerprints.add(candidate.entry.fingerprint)) {
                continue;
            }
            candidates.add(candidate);
        }
        return candidates;
    }

    private PoppedCandidate selectClosestTrustCandidate(QueueEntry user1, List<PoppedCandidate> candidates) {
        return candidates.stream()
                .min(Comparator.comparingInt(candidate ->
                        Math.abs(user1.trustScore - candidate.entry.trustScore)))
                .orElse(null);
    }

    private boolean sameUser(QueueEntry user1, QueueEntry user2) {
        return user1 != null
                && user2 != null
                && user1.fingerprint != null
                && user1.fingerprint.equals(user2.fingerprint);
    }

    private void requeueCandidatesIfWaiting(String queueKey, List<PoppedCandidate> candidates, PoppedCandidate selected) {
        for (PoppedCandidate candidate : candidates) {
            if (selected != null && candidate == selected) {
                continue;
            }
            requeueIfWaiting(queueKey, candidate.entry, candidate.json);
        }
    }

    private void requeueCandidatesForceWaiting(String queueKey, List<PoppedCandidate> candidates, PoppedCandidate selected) {
        for (PoppedCandidate candidate : candidates) {
            if (selected != null && candidate == selected) {
                continue;
            }
            requeueForceWaiting(queueKey, candidate.entry, candidate.json);
        }
    }

    private void requeueIfWaiting(String queueKey, QueueEntry entry, String json) {
        if (entry == null || json == null) {
            return;
        }
        if (isUserLocked(entry.fingerprint)) {
            logger.info("[MATCH_REJECT] skipping requeue, user locked {}", entry.fingerprint);
            return;
        }
        if (hasActiveRoom(entry.fingerprint)) {
            logger.info("[MATCH_REJECT] skipping requeue, user already in active room {}", entry.fingerprint);
            return;
        }
        if (isWaitingAndSessionActive(entry) && !hasActiveRoom(entry.fingerprint)) {
            setUserState(entry.fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
            redisTemplate.opsForList().rightPush(queueKey, json);
            logger.debug("[MATCH REQUEUE] Requeued {}", entry.fingerprint);
            logger.info("[MATCH_REQUEUE] user returned to queue {}", entry.fingerprint);
        } else {
            markLeftIfInactive(entry);
        }
    }

    private void requeueForceWaiting(String queueKey, QueueEntry entry, String json) {
        if (entry == null || json == null || entry.fingerprint == null || entry.fingerprint.isBlank()) {
            return;
        }
        if (hasActiveRoom(entry.fingerprint)) {
            logger.info("[MATCH_REJECT] skipping requeue, user already in active room {}", entry.fingerprint);
            return;
        }
        if (isUserLocked(entry.fingerprint)) {
            logger.info("[MATCH_REJECT] skipping requeue, user locked {}", entry.fingerprint);
            return;
        }
        if (hasSessionActive(entry.fingerprint)) {
            setUserState(entry.fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
            redisTemplate.opsForList().rightPush(queueKey, json);
            logger.debug("[MATCH REQUEUE/FORCED] Requeued {}", entry.fingerprint);
            logger.info("[MATCH_REQUEUE] user returned to queue {}", entry.fingerprint);
            return;
        }
        markLeftIfInactive(entry);
    }

    private void resetToWaitingIfEligible(QueueEntry entry) {
        if (entry == null || entry.fingerprint == null || entry.fingerprint.isBlank()) {
            return;
        }
        if (hasSessionActive(entry.fingerprint) && !hasActiveRoom(entry.fingerprint)) {
            setUserState(entry.fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
            return;
        }
        markLeftIfInactive(entry);
    }

    private void markLeftIfInactive(QueueEntry entry) {
        if (entry != null && !hasSessionActive(entry.fingerprint) && !hasActiveRoom(entry.fingerprint)) {
            setUserState(entry.fingerprint, STATE_LEFT, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void cleanupFailedRoom(String roomId, QueueEntry user1, PoppedCandidate selected) {
        redisTemplate.delete(ROOM_KEY_PREFIX + roomId);
        redisTemplate.delete(MATCH_ROOM_PREFIX + roomId);
        redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
        if (user1 != null) {
            resetFailedMatchUser(user1.fingerprint);
        }
        if (selected != null && selected.entry != null) {
            resetFailedMatchUser(selected.entry.fingerprint);
        }
    }

    private void resetFailedMatchUser(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return;
        }
        redisTemplate.delete(getActiveRoomKey(fingerprint));
        redisTemplate.delete(getUserRoomKey(fingerprint));
        redisTemplate.delete(MATCH_TIME_PREFIX + fingerprint);
        redisTemplate.opsForValue().set(
                getPresenceKey(fingerprint),
                PENDING_PRESENCE_VALUE,
                PENDING_PRESENCE_TTL_SECONDS,
                TimeUnit.SECONDS
        );
        redisTemplate.opsForValue().set(
                getSessionActiveKey(fingerprint),
                "1",
                PENDING_PRESENCE_TTL_SECONDS,
                TimeUnit.SECONDS
        );
        setUserState(fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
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

    private boolean isWaitingAndSessionActive(QueueEntry entry) {
        return entry != null
                && STATE_WAITING.equals(getUserState(entry.fingerprint))
                && hasSessionActive(entry.fingerprint);
    }

    private boolean hasSessionActive(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return false;
        }
        if (Boolean.TRUE.equals(redisTemplate.hasKey(getSessionActiveKey(fingerprint)))) {
            return true;
        }
        return getPresenceValue(fingerprint) != null;
    }

    private boolean hasActiveRoom(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return false;
        }
        if (Boolean.TRUE.equals(redisTemplate.hasKey(getActiveRoomKey(fingerprint)))) {
            return true;
        }
        String presence = getPresenceValue(fingerprint);
        return presence != null && !PENDING_PRESENCE_VALUE.equals(presence);
    }

    private Map<String, String> acquireUserLocks(String fingerprint1, String fingerprint2) {
        List<String> fingerprints = new ArrayList<>();
        fingerprints.add(fingerprint1);
        if (!fingerprint1.equals(fingerprint2)) {
            fingerprints.add(fingerprint2);
        }
        fingerprints.sort(String::compareTo);

        Map<String, String> lockTokens = new HashMap<>();
        for (String fingerprint : fingerprints) {
            String token = UUID.randomUUID().toString();
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(
                    getUserLockKey(fingerprint), token, USER_LOCK_TTL_SECONDS, TimeUnit.SECONDS);
            if (!Boolean.TRUE.equals(acquired)) {
                releaseUserLocks(lockTokens);
                return Map.of();
            }
            lockTokens.put(fingerprint, token);
        }
        return lockTokens;
    }

    private void releaseUserLocks(Map<String, String> lockTokens) {
        if (lockTokens == null || lockTokens.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> lock : lockTokens.entrySet()) {
            String lockKey = getUserLockKey(lock.getKey());
            String currentToken = redisTemplate.opsForValue().get(lockKey);
            if (lock.getValue().equals(currentToken)) {
                redisTemplate.delete(lockKey);
            }
        }
    }

    private String getUserState(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return STATE_LEFT;
        }
        return redisTemplate.opsForValue().get(getUserStateKey(fingerprint));
    }

    private void setUserState(String fingerprint, String state, long timeout, TimeUnit unit) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return;
        }
        redisTemplate.opsForValue().set(getUserStateKey(fingerprint), state, timeout, unit);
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
        logger.info("[PARTNER_LEFT] room={} sender={}", roomId, fingerprint);
    }

    public boolean isActive(String fingerprint) {
        String presence = getPresenceValue(fingerprint);
        return presence != null && !PENDING_PRESENCE_VALUE.equals(presence);
    }

    public String getSessionId(String fingerprint) {
        String presence = getPresenceValue(fingerprint);
        return (presence == null || PENDING_PRESENCE_VALUE.equals(presence)) ? null : presence;
    }

    public boolean acknowledgeMatch(String fingerprint, String roomId) {
        if (fingerprint == null || fingerprint.isBlank() || roomId == null || roomId.isBlank()) {
            return false;
        }
        cleanupExpiredPendingMatches();
        String key = MATCH_ROOM_PREFIX + roomId;
        String raw = redisTemplate.opsForValue().get(key);
        if (raw == null) {
            return false;
        }
        try {
            MatchRoomState state = objectMapper.readValue(raw, MatchRoomState.class);
            if (!fingerprint.equals(state.user1) && !fingerprint.equals(state.user2)) {
                return false;
            }

            if (fingerprint.equals(state.user1)) {
                state.ack1 = true;
            }
            if (fingerprint.equals(state.user2)) {
                state.ack2 = true;
            }

            if (state.ack1 && state.ack2) {
                state.status = MATCH_STATUS_ACTIVE;
                redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
                redisTemplate.opsForValue().set(
                        key,
                        objectMapper.writeValueAsString(state),
                        sessionTimeoutMinutes,
                        TimeUnit.MINUTES
                );
                return true;
            }

            redisTemplate.opsForValue().set(
                    key,
                    objectMapper.writeValueAsString(state),
                    MATCH_ACK_TTL_SECONDS,
                    TimeUnit.SECONDS
            );
            return true;
        } catch (Exception ex) {
            logger.error("[MATCH ACK] Failed to process ack for room {}", roomId, ex);
            return false;
        }
    }

    public MatchRecoveryStatus getMatchStatus(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return new MatchRecoveryStatus("", "");
        }
        cleanupExpiredPendingMatches();
        String roomId = getSessionId(fingerprint);
        if (roomId == null || roomId.isBlank()) {
            return new MatchRecoveryStatus("", "");
        }
        String raw = redisTemplate.opsForValue().get(MATCH_ROOM_PREFIX + roomId);
        if (raw == null) {
            return new MatchRecoveryStatus(roomId, "");
        }
        try {
            MatchRoomState state = objectMapper.readValue(raw, MatchRoomState.class);
            if (!fingerprint.equals(state.user1) && !fingerprint.equals(state.user2)) {
                return new MatchRecoveryStatus("", "");
            }
            return new MatchRecoveryStatus(roomId, state.status);
        } catch (Exception ex) {
            logger.error("[MATCH STATUS] Failed to parse status for room {}", roomId, ex);
            return new MatchRecoveryStatus(roomId, "");
        }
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
        if (!Boolean.TRUE.equals(reserved)) {
            return false;
        }
        redisTemplate.opsForValue().set(
                getSessionActiveKey(fingerprintHash),
                "1",
                PENDING_PRESENCE_TTL_SECONDS,
                TimeUnit.SECONDS
        );
        return true;
    }

    private void markMatched(String fingerprintHash, String roomId) {
        setUserState(fingerprintHash, STATE_MATCHED, sessionTimeoutMinutes, TimeUnit.MINUTES);
        redisTemplate.opsForValue().set(
                getActiveRoomKey(fingerprintHash),
                roomId,
                sessionTimeoutMinutes,
                TimeUnit.MINUTES
        );
        redisTemplate.opsForValue().set(
                getUserRoomKey(fingerprintHash),
                roomId,
                sessionTimeoutMinutes,
                TimeUnit.MINUTES
        );
        redisTemplate.opsForValue().set(
                getSessionActiveKey(fingerprintHash),
                "1",
                sessionTimeoutMinutes,
                TimeUnit.MINUTES
        );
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
        setUserState(fingerprintHash, STATE_LEFT, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
        String roomId = redisTemplate.opsForValue().get(getActiveRoomKey(fingerprintHash));
        if (roomId != null && !roomId.isBlank()) {
            redisTemplate.delete(MATCH_ROOM_PREFIX + roomId);
            redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
        }
        redisTemplate.delete(getPresenceKey(fingerprintHash));
        redisTemplate.delete(getSessionActiveKey(fingerprintHash));
        redisTemplate.delete(getActiveRoomKey(fingerprintHash));
        redisTemplate.delete(getUserRoomKey(fingerprintHash));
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

    private String getUserStateKey(String fingerprintHash) {
        return USER_STATE_PREFIX + fingerprintHash;
    }

    private String getSessionActiveKey(String fingerprintHash) {
        return SESSION_ACTIVE_PREFIX + fingerprintHash;
    }

    private String getActiveRoomKey(String fingerprintHash) {
        return ACTIVE_ROOM_PREFIX + fingerprintHash;
    }

    private String getUserLockKey(String fingerprintHash) {
        return USER_LOCK_PREFIX + fingerprintHash;
    }

    private String getUserRoomKey(String fingerprintHash) {
        return USER_ROOM_PREFIX + fingerprintHash;
    }

    private boolean isUserLocked(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.hasKey(getUserLockKey(fingerprint)));
    }

    private void savePendingMatchState(String roomId, String user1, String user2) throws Exception {
        MatchRoomState state = new MatchRoomState(user1, user2);
        redisTemplate.opsForValue().set(
                MATCH_ROOM_PREFIX + roomId,
                objectMapper.writeValueAsString(state),
                MATCH_ACK_TTL_SECONDS,
                TimeUnit.SECONDS
        );
        redisTemplate.opsForSet().add(MATCH_PENDING_ROOMS_KEY, roomId);
    }

    private void cleanupExpiredPendingMatches() {
        Set<String> rooms = redisTemplate.opsForSet().members(MATCH_PENDING_ROOMS_KEY);
        if (rooms == null || rooms.isEmpty()) {
            return;
        }
        for (String roomId : rooms) {
            String key = MATCH_ROOM_PREFIX + roomId;
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null) {
                recoverPendingUsersFromUserRoom(roomId);
                redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
                continue;
            }
            try {
                MatchRoomState state = objectMapper.readValue(raw, MatchRoomState.class);
                if (MATCH_STATUS_ACTIVE.equals(state.status)) {
                    redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
                    continue;
                }
                long ageMs = System.currentTimeMillis() - state.createdAt;
                if (ageMs >= MATCH_ACK_TTL_SECONDS * 1000L) {
                    resetFailedMatchUser(state.user1);
                    resetFailedMatchUser(state.user2);
                    requeueUserByActiveRoom(roomId, state.user1);
                    requeueUserByActiveRoom(roomId, state.user2);
                    redisTemplate.delete(ROOM_KEY_PREFIX + roomId);
                    redisTemplate.delete(key);
                    redisTemplate.opsForSet().remove(MATCH_PENDING_ROOMS_KEY, roomId);
                }
            } catch (Exception ex) {
                logger.error("[MATCH RECOVERY] Failed while cleaning room {}", roomId, ex);
            }
        }
    }

    private void recoverPendingUsersFromUserRoom(String roomId) {
        Set<String> userRoomKeys = redisTemplate.keys(USER_ROOM_PREFIX + "*");
        if (userRoomKeys == null || userRoomKeys.isEmpty()) {
            return;
        }
        for (String key : userRoomKeys) {
            String mappedRoomId = redisTemplate.opsForValue().get(key);
            if (!roomId.equals(mappedRoomId)) {
                continue;
            }
            String fingerprint = key.substring(USER_ROOM_PREFIX.length());
            resetFailedMatchUser(fingerprint);
            requeueUserByActiveRoom(roomId, fingerprint);
            redisTemplate.delete(key);
        }
        redisTemplate.delete(ROOM_KEY_PREFIX + roomId);
    }

    private void requeueUserByActiveRoom(String roomId, String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank() || isUserLocked(fingerprint)) {
            return;
        }
        if (hasActiveRoom(fingerprint)) {
            return;
        }
        String queueJson;
        try {
            int trustScore = reputationEngineService.getTrustScore(fingerprint);
            queueJson = objectMapper.writeValueAsString(new QueueEntry(fingerprint, trustScore, System.currentTimeMillis()));
        } catch (Exception ex) {
            logger.error("[MATCH RECOVERY] unable to rebuild queue entry for {}", fingerprint, ex);
            return;
        }
        Set<String> interests = redisTemplate.opsForSet().members(INTEREST_REGISTRY_KEY);
        if (interests == null || interests.isEmpty()) {
            redisTemplate.opsForSet().add(INTEREST_REGISTRY_KEY, "general");
            interests = Set.of("general");
        }
        String targetQueue = null;
        for (String interest : interests) {
            String queueKey = getQueueKey(interest);
            List<String> queueEntries = redisTemplate.opsForList().range(queueKey, 0, -1);
            if (queueEntries == null) {
                continue;
            }
            for (String entry : queueEntries) {
                try {
                    QueueEntry parsed = objectMapper.readValue(entry, QueueEntry.class);
                    if (fingerprint.equals(parsed.fingerprint)) {
                        targetQueue = queueKey;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            if (targetQueue != null) {
                break;
            }
        }
        if (targetQueue == null) {
            targetQueue = getQueueKey("general");
            redisTemplate.opsForSet().add(INTEREST_REGISTRY_KEY, "general");
        }
        if (hasSessionActive(fingerprint) && !isFingerprintInQueue(targetQueue, fingerprint)) {
            setUserState(fingerprint, STATE_WAITING, PENDING_PRESENCE_TTL_SECONDS, TimeUnit.SECONDS);
            redisTemplate.opsForList().rightPush(targetQueue, queueJson);
            logger.info("[MATCH_REQUEUE] user returned to queue {}", fingerprint);
        }
    }

    private boolean isFingerprintInQueue(String queueKey, String fingerprint) {
        List<String> queueEntries = redisTemplate.opsForList().range(queueKey, 0, -1);
        if (queueEntries == null || queueEntries.isEmpty()) {
            return false;
        }
        for (String entry : queueEntries) {
            try {
                QueueEntry parsed = objectMapper.readValue(entry, QueueEntry.class);
                if (fingerprint.equals(parsed.fingerprint)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }
}
