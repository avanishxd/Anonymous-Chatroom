package chat.anonymous.app.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class SessionService {

    private static final Logger logger = LoggerFactory.getLogger(SessionService.class);
    private static final String SESSION_KEY_PREFIX = "session:";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    @Value("${app.server-secret:${app.server-salt:DevOnlyChangeMeSetEnvInProduction}}")
    private String serverSecret;

    @Value("${app.session.timeout-minutes:30}")
    private long sessionTimeoutMinutes;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public SessionService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;

        Gauge.builder("chat.active.sessions", this, SessionService::countActiveSessions)
                .description("Number of active session tokens currently stored")
                .register(this.meterRegistry);
    }

    public String initializeSession(String fingerprint) {
        String fingerprintHash = secureFingerprintHash(fingerprint);
        String sessionToken = generateSessionToken(fingerprintHash);

        long createdAt = Instant.now().toEpochMilli();
        long expiresAt = Instant.now().plus(sessionTimeoutMinutes, ChronoUnit.MINUTES).toEpochMilli();
        SessionRecord sessionRecord = new SessionRecord(fingerprintHash, createdAt, expiresAt);

        String key = getSessionKey(sessionToken);
        try {
            String payload = objectMapper.writeValueAsString(sessionRecord);
            redisTemplate.opsForValue().set(key, payload, sessionTimeoutMinutes, TimeUnit.MINUTES);
        } catch (JsonProcessingException e) {
            logger.error("Failed to serialize session payload for token {}", sessionToken, e);
            throw new IllegalStateException("Unable to initialize session");
        }

        return sessionToken;
    }

    public String secureFingerprintHash(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return "";
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec secretKey = new SecretKeySpec(serverSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(secretKey);
            byte[] digest = mac.doFinal((fingerprint + serverSecret).getBytes(StandardCharsets.UTF_8));
            return bytesToHex(digest);
        } catch (Exception e) {
            logger.error("Failed to compute secure fingerprint hash", e);
            throw new IllegalStateException("Unable to secure fingerprint hash");
        }
    }

    public boolean isValidSession(String sessionToken) {
        SessionRecord session = getSessionRecord(sessionToken);
        if (session == null) {
            return false;
        }
        if (session.expiresAt <= Instant.now().toEpochMilli()) {
            redisTemplate.delete(getSessionKey(sessionToken));
            return false;
        }
        return true;
    }

    public String getFingerprintForSession(String sessionToken) {
        SessionRecord session = getSessionRecord(sessionToken);
        if (session == null || session.expiresAt <= Instant.now().toEpochMilli()) {
            return null;
        }
        return session.fingerprintHash;
    }

    private SessionRecord getSessionRecord(String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) {
            return null;
        }

        String raw = redisTemplate.opsForValue().get(getSessionKey(sessionToken));
        if (raw == null || raw.isBlank()) {
            return null;
        }

        try {
            return objectMapper.readValue(raw, SessionRecord.class);
        } catch (JsonProcessingException e) {
            logger.warn("Failed to deserialize session payload for token {}", sessionToken, e);
            redisTemplate.delete(getSessionKey(sessionToken));
            return null;
        }
    }

    private String getSessionKey(String sessionToken) {
        return SESSION_KEY_PREFIX + sessionToken;
    }

    public double countActiveSessions() {
        try {
            var keys = redisTemplate.keys(SESSION_KEY_PREFIX + "*");
            return keys != null ? keys.size() : 0;
        } catch (Exception ex) {
            logger.debug("Failed to count active sessions", ex);
            return 0;
        }
    }

    private String generateSessionToken(String fingerprintHash) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // Add UUID to ensure unique sessions even for the same device (e.g., if they clear local storage)
            String input = fingerprintHash + serverSecret + UUID.randomUUID().toString();
            byte[] encodedhash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(encodedhash);
        } catch (NoSuchAlgorithmException e) {
            return UUID.randomUUID().toString(); // Fallback to UUID if SHA-256 is unavailable
        }
    }

    private String bytesToHex(byte[] hash) {
        StringBuilder hexString = new StringBuilder(2 * hash.length);
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if(hex.length() == 1) {
                hexString.append('0');
            }
            hexString.append(hex);
        }
        return hexString.toString();
    }

    private static class SessionRecord {
        public String fingerprintHash;
        public long createdAt;
        public long expiresAt;

        public SessionRecord() {
        }

        public SessionRecord(String fingerprintHash, long createdAt, long expiresAt) {
            this.fingerprintHash = fingerprintHash;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
        }
    }
}
