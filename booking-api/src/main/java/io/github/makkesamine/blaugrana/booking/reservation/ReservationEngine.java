package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;

/**
 * Temporary seat reservations in Redis. Every change is one Lua script, so it is all-or-nothing and
 * nobody can slip in between two steps. PostgreSQL stays the final judge of a sale (unique ticket per
 * seat and match); this engine only decides who may buy a seat right now.
 */
public class ReservationEngine {

    private final ReactiveStringRedisTemplate redis;
    private final ReservationProperties props;
    private final Clock clock;
    private final LuaScripts scripts;
    private final int seatCount;

    public ReservationEngine(
            ReactiveStringRedisTemplate redis, ReservationProperties props, Clock clock, LuaScripts scripts, int seatCount) {
        this.redis = redis;
        this.props = props;
        this.clock = clock;
        this.scripts = scripts;
        this.seatCount = seatCount;
    }

    static String stateKey(long match) { return "state:{" + match + "}"; }
    static String expiryKey(long match) { return "holdexp:{" + match + "}"; }
    static String deltasKey(long match) { return "deltas:{" + match + "}"; }
    static String idemKey(long match, String user, String key) { return "idem:{" + match + "}:" + user + ":" + key; }
    public static final String ACTIVE_MATCHES = "matches:active";

    public Mono<ReserveOutcome> reserve(long match, UUID user, List<Integer> seatIds, String idempotencyKey) {
        for (int s : seatIds) {
            if (s < 1 || s > seatCount) {
                return Mono.just(new ReserveOutcome.Invalid("unknown seat " + s));
            }
        }
        String holdId = UUID.randomUUID().toString();
        boolean idem = idempotencyKey != null && !idempotencyKey.isBlank();
        List<String> keys = List.of(stateKey(match), expiryKey(match), deltasKey(match),
                idem ? idemKey(match, user.toString(), idempotencyKey) : idemKey(match, user.toString(), "none"));
        List<String> args = new ArrayList<>(List.of(
                Long.toString(match), holdId, user.toString(), Long.toString(clock.millis()),
                Long.toString(props.holdTtl().toMillis()), Integer.toString(props.maxSeats()), idem ? "1" : "0"));
        seatIds.forEach(s -> args.add(Integer.toString(s)));
        return redis.execute(scripts.reserve, keys, args).next().flatMap(result -> {
            long code = asLong(result.get(0));
            return switch ((int) code) {
                case 1 -> redis.opsForSet().add(ACTIVE_MATCHES, Long.toString(match))
                        .thenReturn((ReserveOutcome) new ReserveOutcome.Held(
                                (String) result.get(1), Instant.ofEpochMilli(asLong(result.get(2))), false));
                case 2 -> {
                    String[] parts = ((String) result.get(1)).split("\\|");
                    yield Mono.just((ReserveOutcome) new ReserveOutcome.Held(parts[0], Instant.ofEpochMilli(Long.parseLong(parts[1])), true));
                }
                case 0 -> Mono.just((ReserveOutcome) new ReserveOutcome.Conflict(
                        result.subList(1, result.size()).stream().map(o -> Integer.parseInt(o.toString())).toList()));
                default -> Mono.just((ReserveOutcome) new ReserveOutcome.Invalid(String.valueOf(result.get(1))));
            };
        });
    }

    /** @return the number of seats freed; 0 if the hold is unknown or belongs to someone else. */
    public Mono<Long> release(long match, UUID user, String holdId) {
        return redis.execute(scripts.release, List.of(stateKey(match), expiryKey(match), deltasKey(match)),
                List.of(Long.toString(match), holdId, user.toString())).next().map(ReservationEngine::asLong);
    }

    public Mono<ExtendOutcome> extend(long match, UUID user, String holdId) {
        return redis.execute(scripts.extend, List.of(expiryKey(match)),
                List.of(Long.toString(match), holdId, user.toString(), Long.toString(clock.millis()),
                        Long.toString(props.extension().toMillis()))).next().map(result -> {
            long code = asLong(result.get(0));
            if (code == 1) {
                return (ExtendOutcome) new ExtendOutcome.Extended(Instant.ofEpochMilli(asLong(result.get(1))));
            }
            return code == -1 ? new ExtendOutcome.AlreadyExtended() : new ExtendOutcome.NotFound();
        });
    }

    /** Frees the expired holds of a match. */
    public Mono<Long> sweep(long match) {
        return redis.execute(scripts.sweep, List.of(stateKey(match), expiryKey(match), deltasKey(match)),
                List.of(Long.toString(match), Long.toString(clock.millis()), Integer.toString(props.sweepBatch())))
                .next().map(ReservationEngine::asLong);
    }

    /** What the engine knows about a hold: its seats and expiry; empty if it is unknown, expired or not the user's. */
    public record HoldInfo(String holdId, List<Integer> seats, Instant expiresAt) {}

    public Mono<HoldInfo> holdInfo(long match, UUID user, String holdId) {
        return redis.opsForValue().get("uhold:{" + match + "}:" + user)
                .filter(holdId::equals)
                .flatMap(h -> redis.opsForSet().members("hseats:{" + match + "}:" + holdId).collectList())
                .filter(seats -> !seats.isEmpty())
                .flatMap(seats -> redis.opsForZSet().score(expiryKey(match), seats.get(0) + "|" + holdId)
                        .map(score -> new HoldInfo(holdId, seats.stream().map(Integer::valueOf).sorted().toList(),
                                Instant.ofEpochMilli(score.longValue()))))
                .filter(info -> info.expiresAt().toEpochMilli() > clock.millis());
    }

    private static final org.springframework.data.redis.core.script.RedisScript<Long> DETACH =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0", Long.class);

    /**
     * Once a hold is being paid for, it is no longer "the user's current selection": choosing other seats must
     * not free it. It still ends with the payment, a cancellation or its expiry.
     */
    public Mono<Void> detach(long match, UUID user, String holdId) {
        return redis.execute(DETACH, List.of("uhold:{" + match + "}:" + user), List.of(holdId)).then();
    }

    /** Gives the hold back to the user when the order could not be written. */
    public Mono<Void> attach(long match, UUID user, String holdId) {
        return redis.opsForValue().setIfAbsent("uhold:{" + match + "}:" + user, holdId, props.holdTtl()).then();
    }

    /** Marks seats sold in Redis (after the database has recorded the tickets). */
    public Mono<Long> markSold(long match, String holdId, List<Integer> seats) {
        List<String> args = new ArrayList<>(List.of(Long.toString(match), holdId == null ? "-" : holdId));
        seats.forEach(s -> args.add(Integer.toString(s)));
        return redis.execute(scripts.sold, List.of(stateKey(match), expiryKey(match), deltasKey(match)), args)
                .next().map(ReservationEngine::asLong);
    }

    private List<String> seatKeys(long match) {
        return List.of(stateKey(match), expiryKey(match), deltasKey(match));
    }

    private static List<String> matchAndSeats(long match, List<Integer> seats, String... extra) {
        List<String> args = new ArrayList<>();
        args.add(Long.toString(match));
        args.addAll(List.of(extra));
        seats.forEach(s -> args.add(Integer.toString(s)));
        return args;
    }

    /** Seats of cancelled tickets become free again. */
    public Mono<Long> unsell(long match, List<Integer> seats) {
        return redis.execute(scripts.unsell, seatKeys(match), matchAndSeats(match, seats)).next().map(ReservationEngine::asLong);
    }

    /** @return true if every seat could be closed; false (nothing changed) if one is held or sold. */
    public Mono<Boolean> block(long match, List<Integer> seats, boolean force) {
        return redis.execute(scripts.block, seatKeys(match), matchAndSeats(match, seats, force ? "1" : "0")).next()
                .map(r -> asLong(r.get(0)) == 1);
    }

    public Mono<Long> unblock(long match, List<Integer> seats) {
        return redis.execute(scripts.unblock, seatKeys(match), matchAndSeats(match, seats)).next().map(ReservationEngine::asLong);
    }

    private static final org.springframework.data.redis.core.script.RedisScript<Long> SEAT_STATE =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "return redis.call('BITFIELD', KEYS[1], 'GET', 'u2', '#' .. ARGV[1])[1]", Long.class);

    /** Seat state: 0 free, 1 held, 2 sold, 3 blocked. */
    public Mono<Integer> seatState(long match, int seat) {
        return redis.execute(SEAT_STATE, List.of(stateKey(match)), List.of(Integer.toString(seat))).next().map(Long::intValue);
    }

    static long asLong(Object o) {
        if (o instanceof java.util.Collection<?> c) { // a script that returns one integer comes back as a one-item list
            return asLong(c.iterator().next());
        }
        return o instanceof Number n ? n.longValue() : Long.parseLong(o.toString());
    }
}
