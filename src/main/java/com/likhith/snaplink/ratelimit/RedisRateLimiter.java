package com.likhith.snaplink.ratelimit;

import java.time.Clock;
import java.time.Duration;

import com.likhith.snaplink.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fixed-window rate limiter backed by Redis.
 *
 * <p>Each client gets one counter per minute ({@code rl:<client>:<minute>}), incremented
 * with the atomic INCR command and expired after the window. Because the state lives in
 * Redis, the limit is enforced correctly across every replica in the Kubernetes deployment.
 * If Redis is down the limiter fails open, so an outage doesn't block all users.
 */
@Component
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    private static final long WINDOW_SECONDS = 60;

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final int limit;

    public RedisRateLimiter(StringRedisTemplate redis, Clock clock, AppProperties properties) {
        this.redis = redis;
        this.clock = clock;
        this.limit = properties.rateLimit().requestsPerMinute();
    }

    @Override
    public Decision tryAcquire(String clientKey) {
        long epochSecond = clock.instant().getEpochSecond();
        long window = epochSecond / WINDOW_SECONDS;
        long retryAfter = WINDOW_SECONDS - (epochSecond % WINDOW_SECONDS);
        String key = "rl:" + clientKey + ":" + window;

        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofSeconds(WINDOW_SECONDS));
            }
            long used = count == null ? 0 : count;
            boolean allowed = used <= limit;
            int remaining = (int) Math.max(0, limit - used);
            return new Decision(allowed, limit, remaining, retryAfter);
        } catch (DataAccessException e) {
            log.warn("Rate limiter unavailable, allowing request: {}", e.getMessage());
            return new Decision(true, limit, limit, 0);
        }
    }
}
