package chat.anonymous.app.service;

import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class ReputationEngineService {

    private static final String REPUTATION_KEY_PREFIX = "reputation:";
    private static final String RAPID_DISCONNECT_KEY_PREFIX = "rapid_disconnect:";
    private static final String SESSION_TOXIC_KEY_PREFIX = "session_toxic:";
    private static final String MUTE_KEY_PREFIX = "mute:";

    private static final int DEFAULT_TRUST_SCORE = 50;
    private static final long RAPID_DISCONNECT_WINDOW_SECONDS = 3600;
    private static final int RAPID_DISCONNECT_ESCALATION_THRESHOLD = 3;
    private static final long MUTE_DURATION_SECONDS = 10;
    private static final int TOXIC_MUTE_THRESHOLD = 3;

    private final StringRedisTemplate redisTemplate;

    public ReputationEngineService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    // ── Trust Score ────────────────────────────────────────────────

    public int getTrustScore(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return DEFAULT_TRUST_SCORE;
        }
        ensureProfile(fingerprintHash);
        String key = keyFor(fingerprintHash);
        Object raw = redisTemplate.opsForHash().get(key, "trustScore");
        return raw == null ? DEFAULT_TRUST_SCORE : clampTrust(parseInt(raw, DEFAULT_TRUST_SCORE));
    }

    // ── Trust Bucket Classification ───────────────────────────────

    public enum TrustBucket { LOW, MEDIUM, HIGH }

    public TrustBucket getTrustBucket(String fingerprintHash) {
        return bucketFor(getTrustScore(fingerprintHash));
    }

    public TrustBucket bucketFor(int trustScore) {
        if (trustScore <= 30) return TrustBucket.LOW;
        if (trustScore <= 70) return TrustBucket.MEDIUM;
        return TrustBucket.HIGH;
    }

    public boolean isShadowBanned(String fingerprintHash) {
        return getTrustScore(fingerprintHash) <= 30;
    }

    public boolean shouldDisconnect(String fingerprintHash) {
        return getTrustScore(fingerprintHash) < 10;
    }

    // ── Message Sent (touch) ──────────────────────────────────────

    public void onMessageSent(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);
        touch(fingerprintHash);
    }

    // ── Tiered AI Behavior Scoring ────────────────────────────────

    public void applyAiBehaviorScore(String fingerprintHash, double toxicityScore) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);
        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        int trust = currentTrust(hashOps, key);
        int toxicCount = parseInt(hashOps.get(key, "toxicCount"), 0);

        if (toxicityScore > 0.85d) {
            trust = clampTrust(trust - 6);
            toxicCount++;
        } else if (toxicityScore > 0.7d) {
            trust = clampTrust(trust - 4);
            toxicCount++;
        } else if (toxicityScore > 0.5d) {
            trust = clampTrust(trust - 2);
            toxicCount++;
        }
        // Non-toxic messages are neutral — no trust change.

        hashOps.put(key, "trustScore", Integer.toString(trust));
        hashOps.put(key, "toxicCount", Integer.toString(toxicCount));
        touch(fingerprintHash);
    }

    // ── Escalating Report Penalty ─────────────────────────────────

    public void applyReportPenalty(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);
        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        int trust = currentTrust(hashOps, key);
        int reports = parseInt(hashOps.get(key, "reportsCount"), 0);

        reports++;
        int penalty = reports >= 3 ? 10 : 5;
        trust = clampTrust(trust - penalty);

        hashOps.put(key, "trustScore", Integer.toString(trust));
        hashOps.put(key, "reportsCount", Integer.toString(reports));
        touch(fingerprintHash);
    }

    // ── Rapid Disconnect with Escalation ──────────────────────────

    public void applyRapidDisconnect(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);

        // Increment rapid-disconnect counter (auto-expires after 1 hour window).
        String rapidKey = RAPID_DISCONNECT_KEY_PREFIX + fingerprintHash;
        Long count = redisTemplate.opsForValue().increment(rapidKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(rapidKey, RAPID_DISCONNECT_WINDOW_SECONDS, TimeUnit.SECONDS);
        }

        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        int trust = currentTrust(hashOps, key);

        // Escalate: 3+ rapid disconnects within window → stronger penalty.
        int penalty = (count != null && count >= RAPID_DISCONNECT_ESCALATION_THRESHOLD) ? 5 : 2;
        trust = clampTrust(trust - penalty);

        hashOps.put(key, "trustScore", Integer.toString(trust));
        touch(fingerprintHash);
    }

    public long getRapidDisconnectCount(String fingerprintHash) {
        String raw = redisTemplate.opsForValue().get(RAPID_DISCONNECT_KEY_PREFIX + fingerprintHash);
        if (raw == null) return 0L;
        try { return Long.parseLong(raw); } catch (NumberFormatException e) { return 0L; }
    }

    // ── Session Completed Reward ──────────────────────────────────

    public void applySessionCompleted(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);
        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        int trust = currentTrust(hashOps, key);
        int sessions = parseInt(hashOps.get(key, "sessionsCompleted"), 0);

        trust = clampTrust(trust + 2);
        sessions++;

        hashOps.put(key, "trustScore", Integer.toString(trust));
        hashOps.put(key, "sessionsCompleted", Integer.toString(sessions));
        touch(fingerprintHash);
    }

    // ── Good Behavior Recovery ────────────────────────────────────

    /**
     * Awards +1 trust for completing a session with zero toxic messages.
     * Called in addition to applySessionCompleted when session was clean.
     */
    public void applyGoodBehavior(String fingerprintHash) {
        if (fingerprintHash == null || fingerprintHash.isBlank()) {
            return;
        }
        ensureProfile(fingerprintHash);
        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        int trust = currentTrust(hashOps, key);

        trust = clampTrust(trust + 1);

        hashOps.put(key, "trustScore", Integer.toString(trust));
        touch(fingerprintHash);
    }

    // ── Session Toxic Message Tracking ────────────────────────────

    public int incrementSessionToxicCount(String roomId, String fingerprintHash) {
        String stKey = SESSION_TOXIC_KEY_PREFIX + roomId + ":" + fingerprintHash;
        Long count = redisTemplate.opsForValue().increment(stKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(stKey, 30, TimeUnit.MINUTES);
        }
        return count != null ? count.intValue() : 1;
    }

    public int getSessionToxicCount(String roomId, String fingerprintHash) {
        String raw = redisTemplate.opsForValue().get(SESSION_TOXIC_KEY_PREFIX + roomId + ":" + fingerprintHash);
        return raw != null ? parseInt(raw, 0) : 0;
    }

    public boolean hasSessionToxicMessages(String roomId, String fingerprintHash) {
        return getSessionToxicCount(roomId, fingerprintHash) > 0;
    }

    public int getToxicMuteThreshold() {
        return TOXIC_MUTE_THRESHOLD;
    }

    // ── Muting ────────────────────────────────────────────────────

    public void muteUser(String fingerprintHash) {
        redisTemplate.opsForValue().set(
                MUTE_KEY_PREFIX + fingerprintHash, "1", MUTE_DURATION_SECONDS, TimeUnit.SECONDS);
    }

    public boolean isUserMuted(String fingerprintHash) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(MUTE_KEY_PREFIX + fingerprintHash));
    }

    // ── Profile Management ────────────────────────────────────────

    private void ensureProfile(String fingerprintHash) {
        String key = keyFor(fingerprintHash);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        if (Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
            return;
        }
        hashOps.putAll(key, Map.of(
                "trustScore", Integer.toString(DEFAULT_TRUST_SCORE),
                "toxicCount", "0",
                "reportsCount", "0",
                "sessionsCompleted", "0",
                "lastUpdated", Long.toString(Instant.now().toEpochMilli())
        ));
    }

    private void touch(String fingerprintHash) {
        redisTemplate.opsForHash().put(
                keyFor(fingerprintHash), "lastUpdated", Long.toString(Instant.now().toEpochMilli()));
    }

    private int currentTrust(HashOperations<String, Object, Object> hashOps, String key) {
        return clampTrust(parseInt(hashOps.get(key, "trustScore"), DEFAULT_TRUST_SCORE));
    }

    private String keyFor(String fingerprintHash) {
        return REPUTATION_KEY_PREFIX + fingerprintHash;
    }

    private int clampTrust(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private int parseInt(Object raw, int fallback) {
        if (raw == null) return fallback;
        try { return Integer.parseInt(raw.toString()); } catch (NumberFormatException e) { return fallback; }
    }
}
