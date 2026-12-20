package io.github.makkesamine.blaugrana.booking.auth;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Fixed-window counter in Redis: at most {@code limit} calls per window and per subject. */
@Component
public class RateLimiter {

    public static class TooManyRequests extends RuntimeException {
        public final long retryAfterSeconds;
        public TooManyRequests(long retryAfterSeconds) {
            super("too many requests");
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final RedisScript<List<Object>> SCRIPT = (RedisScript) new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "return {c, redis.call('PTTL', KEYS[1])}", List.class);

    private final ReactiveStringRedisTemplate redis;

    public RateLimiter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Completes if the call is allowed, fails with {@link TooManyRequests} otherwise. */
    public Mono<Void> check(String bucket, String subject, int limit, Duration window) {
        return redis.execute(SCRIPT, List.of("rl:" + bucket + ":" + subject), List.of(Long.toString(window.toMillis()))).next()
                .flatMap(r -> {
                    long count = ((Number) r.get(0)).longValue();
                    long ttl = Math.max(1, ((Number) r.get(1)).longValue());
                    return count > limit ? Mono.<Void>error(new TooManyRequests((ttl + 999) / 1000)) : Mono.<Void>empty();
                });
    }
}
