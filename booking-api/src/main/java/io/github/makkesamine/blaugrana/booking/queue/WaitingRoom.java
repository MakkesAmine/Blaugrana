package io.github.makkesamine.blaugrana.booking.queue;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Virtual waiting room for big sales. GATHERING: people queue in a random order, so nobody gains by being
 * the first to reload. ADMITTING: they are let in by batches, later arrivals go to the back. A pass is
 * required to reserve while a match has a queue.
 */
@Component
public class WaitingRoom {

    private static final Logger log = LoggerFactory.getLogger(WaitingRoom.class);

    public enum Mode { OFF, GATHERING, ADMITTING }

    public record Status(String state, Long position, Long waiting, Long passSeconds) {}

    // NX: asking again never moves someone who is already waiting
    private static final RedisScript<Long> ENQUEUE = new DefaultRedisScript<>("return redis.call('ZADD', KEYS[1], 'NX', ARGV[1], ARGV[2])", Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final DatabaseClient db;
    private final Clock clock;
    private final int batch;
    private final Duration interval;
    private final Duration passTtl;
    private final boolean jobs;
    private Disposable admitter;

    public WaitingRoom(ReactiveStringRedisTemplate redis, DatabaseClient db, Clock clock,
            @Value("${blaugrana.queue.batch:50}") int batch, @Value("${blaugrana.queue.interval:PT2S}") Duration interval,
            @Value("${blaugrana.queue.pass-ttl:PT10M}") Duration passTtl, @Value("${blaugrana.jobs.enabled:true}") boolean jobs) {
        this.redis = redis;
        this.db = db;
        this.clock = clock;
        this.batch = batch;
        this.interval = interval;
        this.passTtl = passTtl;
        this.jobs = jobs;
    }

    static String queueKey(long match) { return "queue:{" + match + "}"; }
    static String passKey(long match, UUID user) { return "pass:{" + match + "}:" + user; }
    static String modeKey(long match) { return "queuemode:{" + match + "}"; }

    /** The database holds the mode; Redis keeps it a few seconds so that every reservation does not ask. */
    public Mono<Mode> mode(long match) {
        return redis.opsForValue().get(modeKey(match))
                .switchIfEmpty(db.sql("SELECT queue_mode FROM match WHERE id = :m").bind("m", match)
                        .map(r -> r.get("queue_mode", String.class)).one().defaultIfEmpty("OFF")
                        .flatMap(m -> redis.opsForValue().set(modeKey(match), m, Duration.ofSeconds(5)).thenReturn(m)))
                .map(Mode::valueOf);
    }

    public Mono<Boolean> setMode(long match, Mode mode) {
        return db.sql("UPDATE match SET queue_mode = :q WHERE id = :m").bind("q", mode.name()).bind("m", match).fetch().rowsUpdated()
                .flatMap(n -> redis.delete(modeKey(match))
                        .then(mode == Mode.OFF ? redis.delete(queueKey(match)) : Mono.empty())
                        .thenReturn(n > 0));
    }

    /** True if this user may reserve: no queue, or a pass that has not run out. */
    public Mono<Boolean> mayReserve(long match, UUID user) {
        return mode(match).flatMap(m -> m == Mode.OFF ? Mono.just(true) : redis.hasKey(passKey(match, user)));
    }

    /** Takes a place in the queue (once) and says where it stands. */
    public Mono<Status> join(long match, UUID user) {
        return mode(match).flatMap(mode -> {
            if (mode == Mode.OFF) return Mono.just(new Status("OPEN", null, null, null));
            // gathering: a random place among those already there; admitting: behind everyone, by time of arrival
            double score = mode == Mode.GATHERING ? ThreadLocalRandom.current().nextDouble() : clock.millis();
            return redis.getExpire(passKey(match, user)).filter(left -> !left.isZero() && !left.isNegative())
                    .map(left -> new Status("ADMITTED", null, null, left.toSeconds()))
                    .switchIfEmpty(Mono.defer(() -> redis.execute(ENQUEUE, List.of(queueKey(match)), List.of(Double.toString(score), user.toString())).next()
                            // read one after the other: both must be read after the place has been taken
                            .then(redis.opsForZSet().rank(queueKey(match), user.toString()))
                            .flatMap(rank -> redis.opsForZSet().size(queueKey(match))
                                    .map(size -> new Status("WAITING", rank + 1, size, null)))));
        });
    }

    /** Lets the next batch in. ZPOPMIN is atomic, so several servers can run this without admitting anyone twice. */
    public Mono<Long> admit(long match) {
        return redis.opsForZSet().popMin(queueKey(match), batch)
                .concatMap(e -> redis.opsForValue().set("pass:{" + match + "}:" + e.getValue(), "1", passTtl))
                .count();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!jobs) return;
        admitter = Flux.interval(interval).onBackpressureDrop()
                .concatMap(t -> db.sql("SELECT id FROM match WHERE queue_mode = 'ADMITTING'").map(r -> r.get("id", Long.class)).all()
                        .concatMap(this::admit).then().onErrorResume(e -> {
                            log.warn("admission failed: {}", e.toString());
                            return Mono.empty();
                        }))
                .subscribe();
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        if (admitter != null) admitter.dispose();
    }
}
