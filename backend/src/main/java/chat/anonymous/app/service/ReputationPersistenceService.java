package chat.anonymous.app.service;

import chat.anonymous.app.mongo.document.ReputationProfile;
import chat.anonymous.app.mongo.repository.ReputationProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ReputationPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(ReputationPersistenceService.class);
    private static final String REPUTATION_KEY_PREFIX = "reputation:";

    private final StringRedisTemplate redisTemplate;
    private final ReputationProfileRepository reputationProfileRepository;

    public ReputationPersistenceService(StringRedisTemplate redisTemplate, ReputationProfileRepository reputationProfileRepository) {
        this.redisTemplate = redisTemplate;
        this.reputationProfileRepository = reputationProfileRepository;
    }

    @Scheduled(fixedRate = 300000) // Run every 5 minutes
    public void syncReputationToMongo() {
        try {
            Set<String> keys = getReputationKeysUsingScan();
            int successCount = 0;
            int failureCount = 0;

            for (String key : keys) {
                try {
                    String fingerprintHash = key.substring(REPUTATION_KEY_PREFIX.length());
                    Map<Object, Object> rawData = redisTemplate.opsForHash().entries(key);

                    if (rawData.isEmpty()) {
                        continue;
                    }

                    Integer trustScore = parseInt(rawData.get("trustScore"), 50);
                    Integer toxicCount = parseInt(rawData.get("toxicCount"), 0);
                    Integer reportsCount = parseInt(rawData.get("reportsCount"), 0);
                    Integer sessionsCompleted = parseInt(rawData.get("sessionsCompleted"), 0);

                    Optional<ReputationProfile> existingProfileOpt = reputationProfileRepository.findById(fingerprintHash);
                    ReputationProfile profile = existingProfileOpt.orElseGet(ReputationProfile::new);

                    profile.setFingerprintHash(fingerprintHash);
                    profile.setTrustScore(trustScore);
                    profile.setToxicCount(toxicCount);
                    profile.setReportsCount(reportsCount);
                    profile.setSessionsCompleted(sessionsCompleted);
                    profile.setLastUpdated(System.currentTimeMillis());

                    reputationProfileRepository.save(profile);
                    successCount++;
                } catch (Exception e) {
                    log.warn("Failed to sync reputation profile for key: {}", key, e);
                    failureCount++;
                }
            }

            log.info("Reputation sync completed. Success: {}, Failures: {}", successCount, failureCount);

        } catch (Exception e) {
            log.error("Fatal error during reputation sync job. Redis remains active.", e);
        }
    }

    /**
     * Fallback helper to retrieve reputation from Mongo if missing in Redis.
     * Note: This is an optional read fallback and must only be used if Redis is empty.
     */
    public Optional<ReputationProfile> getReputationFromMongo(String fingerprintHash) {
        try {
            return reputationProfileRepository.findById(fingerprintHash);
        } catch (Exception e) {
            log.error("Failed to fallback read reputation from Mongo for {}", fingerprintHash, e);
            return Optional.empty();
        }
    }

    private Set<String> getReputationKeysUsingScan() {
        Set<String> keys = new HashSet<>();
        try {
            redisTemplate.execute((org.springframework.data.redis.core.RedisCallback<Void>) connection -> {
                try (Cursor<byte[]> cursor = connection.scan(ScanOptions.scanOptions().match(REPUTATION_KEY_PREFIX + "*").count(100).build())) {
                    while (cursor.hasNext()) {
                        keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
                    }
                } catch (Exception e) {
                    log.error("Error while scanning Redis keys", e);
                }
                return null;
            });
        } catch (Exception e) {
            log.error("Failed to execute Redis SCAN command", e);
        }
        return keys;
    }

    private Integer parseInt(Object value, Integer defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
