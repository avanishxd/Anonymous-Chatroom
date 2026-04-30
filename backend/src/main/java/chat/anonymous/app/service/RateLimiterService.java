package chat.anonymous.app.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

@Service
public class RateLimiterService {

    @Autowired
    private StringRedisTemplate redisTemplate;

    // LUA Script for Token Bucket Rate Limiting
    // ARGV[1] = Rate (tokens per second)
    // ARGV[2] = Capacity (max burst)
    // ARGV[3] = Current timestamp in seconds
    // ARGV[4] = Requested tokens (usually 1)
    private static final String TOKEN_BUCKET_SCRIPT =
            "local key = KEYS[1] " +
            "local rate = tonumber(ARGV[1]) " +
            "local capacity = tonumber(ARGV[2]) " +
            "local now = tonumber(ARGV[3]) " +
            "local requested = tonumber(ARGV[4]) " +
            "local last_tokens = tonumber(redis.call('HGET', key, 'tokens')) " +
            "if last_tokens == nil then " +
            "  last_tokens = capacity " +
            "end " +
            "local last_refreshed = tonumber(redis.call('HGET', key, 'timestamp')) " +
            "if last_refreshed == nil then " +
            "  last_refreshed = now " +
            "end " +
            "local delta = math.max(0, now - last_refreshed) " +
            "local filled_tokens = math.min(capacity, last_tokens + (delta * rate)) " +
            "local allowed = filled_tokens >= requested " +
            "local new_tokens = filled_tokens " +
            "if allowed then " +
            "  new_tokens = filled_tokens - requested " +
            "end " +
            "redis.call('HSET', key, 'tokens', new_tokens) " +
            "redis.call('HSET', key, 'timestamp', now) " +
            "redis.call('EXPIRE', key, math.ceil(capacity/rate) * 2) " +
            "return allowed and 1 or 0";

    private final DefaultRedisScript<Long> redisScript;

    public RateLimiterService() {
        redisScript = new DefaultRedisScript<>();
        redisScript.setScriptText(TOKEN_BUCKET_SCRIPT);
        redisScript.setResultType(Long.class);
    }

    /**
     * Checks if a request is allowed based on the token bucket algorithm.
     *
     * @param identifier Typically fingerprintHash
     * @param actionType Category of action (e.g., "api", "websocket_msg")
     * @param rate Tokens to add per second
     * @param capacity Maximum burst capacity
     * @return true if allowed, false if rate limited
     */
    public boolean isAllowed(String identifier, String actionType, double rate, int capacity) {
        if (identifier == null || identifier.isBlank() || actionType == null || actionType.isBlank()) {
            return false;
        }
        if (rate <= 0 || capacity <= 0) {
            return false;
        }

        // Cluster-safe key pattern requested: rate:{fingerprintHash}:{action}
        String key = "rate:{" + identifier + "}:" + actionType;
        long now = Instant.now().getEpochSecond();
        
        List<String> keys = Collections.singletonList(key);
        Long result = redisTemplate.execute(
                redisScript, 
                keys, 
                String.valueOf(rate), 
                String.valueOf(capacity), 
                String.valueOf(now), 
                "1"
        );
        
        return result != null && result == 1L;
    }
}
