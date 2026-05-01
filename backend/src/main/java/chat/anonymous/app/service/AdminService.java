package chat.anonymous.app.service;

import chat.anonymous.app.mongo.document.AuditLogDocument;
import chat.anonymous.app.mongo.repository.AuditLogRepository;
import chat.anonymous.app.mongo.document.ReputationProfile;
import chat.anonymous.app.mongo.repository.ReputationProfileRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ReputationEngineService reputationEngineService;
    private final AuditLogRepository auditLogRepository;
    private final ReputationProfileRepository reputationProfileRepository;

    // In-memory counters for analytics (reset on restart — acceptable for dashboard).
    private final AtomicLong totalMessages = new AtomicLong(0);
    private final AtomicLong totalToxicMessages = new AtomicLong(0);
    private final AtomicLong totalMatchAttempts = new AtomicLong(0);
    private final AtomicLong totalMatchSuccesses = new AtomicLong(0);

    public AdminService(StringRedisTemplate redisTemplate,
                        ObjectMapper objectMapper,
                        ReputationEngineService reputationEngineService,
                        AuditLogRepository auditLogRepository,
                        ReputationProfileRepository reputationProfileRepository) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.reputationEngineService = reputationEngineService;
        this.auditLogRepository = auditLogRepository;
        this.reputationProfileRepository = reputationProfileRepository;
    }

    // ── Counter hooks (called from event listeners) ──────────────

    public void recordMessage() { totalMessages.incrementAndGet(); }
    public void recordToxicMessage() { totalToxicMessages.incrementAndGet(); }
    public void recordMatchAttempt() { totalMatchAttempts.incrementAndGet(); }
    public void recordMatchSuccess() { totalMatchSuccesses.incrementAndGet(); }

    // ── Active Sessions ──────────────────────────────────────────

    public List<Map<String, Object>> getActiveSessions() {
        Set<String> roomKeys = redisTemplate.keys("room:*");
        if (roomKeys == null || roomKeys.isEmpty()) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> sessions = new ArrayList<>();
        for (String key : roomKeys) {
            String roomId = key.substring("room:".length());
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null) continue;

            try {
                List<String> users = objectMapper.readValue(raw,
                        objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));

                Long ttl = redisTemplate.getExpire(key);

                // Look up display names from Redis
                String nameA = users.size() > 0 ? lookupSessionName(users.get(0)) : null;
                String nameB = users.size() > 1 ? lookupSessionName(users.get(1)) : null;

                Map<String, Object> session = new LinkedHashMap<>();
                session.put("sessionId", roomId);
                session.put("userA", users.size() > 0 ? users.get(0) : null);
                session.put("userB", users.size() > 1 ? users.get(1) : null);
                session.put("nameA", nameA);
                session.put("nameB", nameB);
                session.put("interest", resolveInterest(roomId));
                session.put("createdAt", estimateCreatedAt(ttl));
                session.put("status", "ACTIVE");
                sessions.add(session);
            } catch (JsonProcessingException e) {
                log.debug("Failed to parse room data for {}", key);
            }
        }
        return sessions;
    }

    // ── Session Detail ───────────────────────────────────────────

    public Map<String, Object> getSessionDetail(String sessionId) {
        String raw = redisTemplate.opsForValue().get("room:" + sessionId);
        if (raw == null) {
            return Map.of("error", "Session not found");
        }

        try {
            List<String> users = objectMapper.readValue(raw,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));

            List<Map<String, Object>> userDetails = new ArrayList<>();
            for (String fp : users) {
                int trust = reputationEngineService.getTrustScore(fp);
                String displayName = lookupSessionName(fp);

                Map<String, Object> userInfo = new LinkedHashMap<>();
                userInfo.put("fingerprintHash", fp);
                userInfo.put("displayName", displayName);
                userInfo.put("trustScore", trust);
                userDetails.add(userInfo);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("sessionId", sessionId);
            result.put("users", userDetails);
            return result;
        } catch (JsonProcessingException e) {
            return Map.of("error", "Failed to parse session data");
        }
    }

    // ── Metrics ──────────────────────────────────────────────────

    public Map<String, Object> getMetrics() {
        Set<String> roomKeys = redisTemplate.keys("room:*");
        int activeSessions = roomKeys != null ? roomKeys.size() : 0;

        // Message rate from Redis sorted set (used by ChatService).
        double messagesPerSecond = computeMessageRate();

        long attempts = totalMatchAttempts.get();
        double matchRate = attempts > 0 ? (double) totalMatchSuccesses.get() / attempts * 100.0 : 0.0;

        long msgs = totalMessages.get();
        double toxicityRate = msgs > 0 ? (double) totalToxicMessages.get() / msgs * 100.0 : 0.0;

        double avgTrust = computeAverageTrustScore();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("activeSessions", activeSessions);
        metrics.put("messagesPerSecond", Math.round(messagesPerSecond * 100.0) / 100.0);
        metrics.put("matchRate", Math.round(matchRate * 100.0) / 100.0);
        metrics.put("toxicityRate", Math.round(toxicityRate * 100.0) / 100.0);
        metrics.put("averageTrustScore", Math.round(avgTrust * 100.0) / 100.0);
        return metrics;
    }

    // ── Events ───────────────────────────────────────────────────

    public List<Map<String, Object>> getRecentEvents() {
        try {
            List<AuditLogDocument> logs = auditLogRepository.findAll(
                    PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent();

            List<Map<String, Object>> events = new ArrayList<>();
            for (AuditLogDocument doc : logs) {
                Map<String, Object> event = new LinkedHashMap<>();
                event.put("type", formatEventType(doc.getEventType()));
                event.put("rawType", doc.getEventType());
                event.put("roomId", doc.getRoomId());
                event.put("actor", maskFingerprint(doc.getActorFingerprint()));
                event.put("details", doc.getDetails());
                event.put("time", doc.getCreatedAt());
                events.add(event);
            }
            return events;
        } catch (Exception e) {
            log.warn("Failed to fetch audit logs: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    // ── User Lookup ──────────────────────────────────────────────

    public Map<String, Object> getUserReputation(String fingerprintHash) {
        String key = "reputation:" + fingerprintHash;
        Map<Object, Object> rawData = redisTemplate.opsForHash().entries(key);
        
        if (!rawData.isEmpty()) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("fingerprintHash", fingerprintHash);
            response.put("trustScore", parseInt(rawData.get("trustScore"), 50));
            response.put("toxicCount", parseInt(rawData.get("toxicCount"), 0));
            response.put("reportsCount", parseInt(rawData.get("reportsCount"), 0));
            response.put("sessionsCompleted", parseInt(rawData.get("sessionsCompleted"), 0));
            
            try {
                Optional<ReputationProfile> profile = reputationProfileRepository.findById(fingerprintHash);
                response.put("lastUpdated", profile.map(p -> p.getLastUpdated() != null ? new Date(p.getLastUpdated()).toInstant().toString() : null).orElse(null));
            } catch (Exception e) {
                response.put("lastUpdated", null);
            }
            return response;
        }
        
        try {
            Optional<ReputationProfile> profileOpt = reputationProfileRepository.findById(fingerprintHash);
            if (profileOpt.isPresent()) {
                ReputationProfile profile = profileOpt.get();
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("fingerprintHash", fingerprintHash);
                response.put("trustScore", profile.getTrustScore() != null ? profile.getTrustScore() : 50);
                response.put("toxicCount", profile.getToxicCount() != null ? profile.getToxicCount() : 0);
                response.put("reportsCount", profile.getReportsCount() != null ? profile.getReportsCount() : 0);
                response.put("sessionsCompleted", profile.getSessionsCompleted() != null ? profile.getSessionsCompleted() : 0);
                response.put("lastUpdated", profile.getLastUpdated() != null ? new Date(profile.getLastUpdated()).toInstant().toString() : null);
                return response;
            }
        } catch (Exception e) {
            log.warn("Failed to fetch user from Mongo", e);
        }
        
        return null; // Not found
    }

    // ── Helpers ───────────────────────────────────────────────────

    private Integer parseInt(Object value, Integer defaultValue) {
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private double computeMessageRate() {
        try {
            String rateKey = "metrics:chat:messages:timestamps";
            long now = System.currentTimeMillis();
            redisTemplate.opsForZSet().removeRangeByScore(rateKey, 0, now - 60_000);
            Long count = redisTemplate.opsForZSet().zCard(rateKey);
            return count == null ? 0.0 : count / 60.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    private double computeAverageTrustScore() {
        Set<String> reputationKeys = redisTemplate.keys("reputation:*");
        if (reputationKeys == null || reputationKeys.isEmpty()) {
            return 50.0;
        }
        long sum = 0;
        int count = 0;
        for (String key : reputationKeys) {
            Object raw = redisTemplate.opsForHash().get(key, "trustScore");
            if (raw != null) {
                try {
                    sum += Integer.parseInt(raw.toString());
                    count++;
                } catch (NumberFormatException ignored) {}
            }
        }
        return count > 0 ? (double) sum / count : 50.0;
    }

    private String resolveInterest(String roomId) {
        // Interest isn't stored on the room key; return "unknown" as graceful fallback.
        return "general";
    }

    private String estimateCreatedAt(Long ttlSeconds) {
        if (ttlSeconds == null || ttlSeconds < 0) return "unknown";
        // TTL is set to sessionTimeoutMinutes at match time; estimate creation.
        long estimatedCreation = System.currentTimeMillis() - ((30 * 60 - ttlSeconds) * 1000);
        return new Date(estimatedCreation).toInstant().toString();
    }

    private String formatEventType(String raw) {
        if (raw == null) return "UNKNOWN";
        return switch (raw) {
            case "toxic_message" -> "TOXIC MESSAGE";
            case "user_reported" -> "USER REPORTED";
            case "rapid_disconnect" -> "RAPID DISCONNECT";
            case "user_connected" -> "NEW MATCH";
            case "chat_ended" -> "CHAT ENDED";
            case "message_sent" -> "MESSAGE SENT";
            default -> raw.toUpperCase().replace("_", " ");
        };
    }

    private String maskFingerprint(String fp) {
        return fp;
    }

    /**
     * Look up the temporary display name for a user from Redis.
     * Returns null if the session has ended or no name was set.
     */
    private String lookupSessionName(String fingerprintHash) {
        try {
            return redisTemplate.opsForValue().get("session_name:" + fingerprintHash);
        } catch (Exception e) {
            return null;
        }
    }
}
