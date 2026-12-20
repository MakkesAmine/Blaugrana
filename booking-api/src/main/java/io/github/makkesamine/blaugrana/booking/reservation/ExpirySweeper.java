package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Frees expired holds. It does not use Redis expiry notifications (they are not delivered on time and
 * are lost when a client is disconnected): it reads the sorted set of expiry times. A short lock makes
 * sure only one instance sweeps a given match at a time.
 */
public class ExpirySweeper {

    private static final Logger log = LoggerFactory.getLogger(ExpirySweeper.class);

    private final ReactiveStringRedisTemplate redis;
    private final ReservationEngine engine;
    private final ReservationProperties.Sweeper settings;
    private final String instanceId = UUID.randomUUID().toString();
    private Disposable subscription;

    public ExpirySweeper(ReactiveStringRedisTemplate redis, ReservationEngine engine, ReservationProperties props) {
        this.redis = redis;
        this.engine = engine;
        this.settings = props.sweeper();
    }

    public void start() {
        subscription = Flux.interval(settings.interval(), Schedulers.parallel())
                .onBackpressureDrop()
                .concatMap(tick -> sweepAllMatches()
                        .onErrorResume(e -> {
                            log.warn("sweep failed: {}", e.toString());
                            return Mono.empty();
                        }))
                .subscribe();
    }

    public void stop() {
        if (subscription != null) {
            subscription.dispose();
        }
    }

    private Mono<Void> sweepAllMatches() {
        return redis.opsForSet().members(ReservationEngine.ACTIVE_MATCHES)
                .concatMap(m -> sweepIfLeader(Long.parseLong(m)))
                .then();
    }

    /** Sweeps the match if no other instance is doing it; empty result when the lock is taken. */
    public Mono<Long> sweepIfLeader(long match) {
        String lock = "sweeper:lock:{" + match + "}";
        return redis.opsForValue().setIfAbsent(lock, instanceId, settings.lockTtl())
                .filter(Boolean::booleanValue)
                .flatMap(got -> engine.sweep(match)
                        .doFinally(sig -> release(lock).subscribe()));
    }

    private Mono<Boolean> release(String lock) {
        // Only delete the lock if it is still ours.
        return redis.opsForValue().get(lock)
                .filter(instanceId::equals)
                .flatMap(v -> redis.delete(lock).map(n -> n > 0))
                .defaultIfEmpty(false);
    }

    static Duration lockDefault() {
        return Duration.ofSeconds(2);
    }
}
