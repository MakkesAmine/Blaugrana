package io.github.makkesamine.blaugrana.booking.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.RedisContainerSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

class ReservationEngineTest extends RedisContainerSupport {

    static ReactiveStringRedisTemplate redis;
    static final AtomicLong MATCH = new AtomicLong(1000);
    final MutableClock clock = new MutableClock(Instant.parse("2027-01-01T12:00:00Z"));
    final ReservationProperties props = new ReservationProperties(Duration.ofMinutes(8), 6, Duration.ofMinutes(4), 500, null);
    final ReservationEngine engine = new ReservationEngine(redis, props, clock, LuaScripts.standard(), 104_123);

    @BeforeAll
    static void connect() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        redis = new ReactiveStringRedisTemplate(factory);
    }

    final long match = MATCH.incrementAndGet();
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();

    private ReserveOutcome.Held held(ReserveOutcome o) {
        assertThat(o).isInstanceOf(ReserveOutcome.Held.class);
        return (ReserveOutcome.Held) o;
    }

    private int state(int seat) {
        return engine.seatState(match, seat).block();
    }

    @Test
    void freeSeatsAreHeldUntilTheExpiryTime() {
        ReserveOutcome.Held h = held(engine.reserve(match, alice, List.of(10, 11, 12), null).block());
        assertThat(h.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(8)));
        assertThat(List.of(state(10), state(11), state(12), state(13))).containsExactly(1, 1, 1, 0);
    }

    @Test
    void aSeatAlreadyHeldRefusesTheWholeRequestAndChangesNothing() {
        held(engine.reserve(match, alice, List.of(20), null).block());
        ReserveOutcome o = engine.reserve(match, bob, List.of(19, 20, 21), null).block();
        assertThat(o).isEqualTo(new ReserveOutcome.Conflict(List.of(20)));
        assertThat(List.of(state(19), state(20), state(21))).containsExactly(0, 1, 0);
    }

    @Test
    void moreThanSixSeatsDuplicatesAndUnknownSeatsAreRefused() {
        assertThat(engine.reserve(match, alice, List.of(1, 2, 3, 4, 5, 6, 7), null).block()).isInstanceOf(ReserveOutcome.Invalid.class);
        assertThat(engine.reserve(match, alice, List.of(1, 1), null).block()).isInstanceOf(ReserveOutcome.Invalid.class);
        assertThat(engine.reserve(match, alice, List.of(), null).block()).isInstanceOf(ReserveOutcome.Invalid.class);
        assertThat(engine.reserve(match, alice, List.of(0), null).block()).isInstanceOf(ReserveOutcome.Invalid.class);
        assertThat(engine.reserve(match, alice, List.of(104_124), null).block()).isInstanceOf(ReserveOutcome.Invalid.class);
        assertThat(state(1)).isZero();
    }

    @Test
    void sixSeatsAreAccepted() {
        held(engine.reserve(match, alice, List.of(1, 2, 3, 4, 5, 6), null).block());
    }

    @Test
    void onlyTheHolderCanReleaseAndThenTheSeatsAreFree() {
        ReserveOutcome.Held h = held(engine.reserve(match, alice, List.of(30, 31), null).block());
        assertThat(engine.release(match, bob, h.holdId()).block()).isZero();
        assertThat(state(30)).isEqualTo(1);
        assertThat(engine.release(match, alice, h.holdId()).block()).isEqualTo(2);
        assertThat(List.of(state(30), state(31))).containsExactly(0, 0);
        // seats can now be taken by someone else
        held(engine.reserve(match, bob, List.of(30), null).block());
    }

    @Test
    void aUserHoldsOnlyOneReservationPerMatchAndTheOldOneIsReplaced() {
        held(engine.reserve(match, alice, List.of(40, 41), null).block());
        held(engine.reserve(match, alice, List.of(41, 42), null).block()); // 41 is hers: allowed
        assertThat(List.of(state(40), state(41), state(42))).containsExactly(0, 1, 1);
    }

    @Test
    void aFailedReplacementKeepsTheOldHold() {
        held(engine.reserve(match, alice, List.of(50), null).block());
        held(engine.reserve(match, bob, List.of(51), null).block());
        assertThat(engine.reserve(match, alice, List.of(51), null).block()).isInstanceOf(ReserveOutcome.Conflict.class);
        assertThat(List.of(state(50), state(51))).containsExactly(1, 1);
    }

    @Test
    void theSweeperFreesExpiredHoldsAndOnlyThose() {
        held(engine.reserve(match, alice, List.of(60), null).block());
        clock.advance(Duration.ofMinutes(5));
        held(engine.reserve(match, bob, List.of(61), null).block());
        clock.advance(Duration.ofMinutes(4)); // alice's hold is 9 minutes old, bob's 4
        assertThat(engine.sweep(match).block()).isEqualTo(1);
        assertThat(List.of(state(60), state(61))).containsExactly(0, 1);
        assertThat(engine.sweep(match).block()).isZero();
    }

    @Test
    void aHoldCanBeExtendedOnceOnly() {
        ReserveOutcome.Held h = held(engine.reserve(match, alice, List.of(70), null).block());
        ExtendOutcome first = engine.extend(match, alice, h.holdId()).block();
        assertThat(first).isEqualTo(new ExtendOutcome.Extended(h.expiresAt().plus(Duration.ofMinutes(4))));
        assertThat(engine.extend(match, alice, h.holdId()).block()).isInstanceOf(ExtendOutcome.AlreadyExtended.class);
        clock.advance(Duration.ofMinutes(9)); // past the original expiry, before the extended one
        assertThat(engine.sweep(match).block()).isZero();
        assertThat(state(70)).isEqualTo(1);
        clock.advance(Duration.ofMinutes(4));
        assertThat(engine.sweep(match).block()).isEqualTo(1);
    }

    @Test
    void aHoldThatIsNotYoursCannotBeExtended() {
        ReserveOutcome.Held h = held(engine.reserve(match, alice, List.of(75), null).block());
        assertThat(engine.extend(match, bob, h.holdId()).block()).isInstanceOf(ExtendOutcome.NotFound.class);
    }

    @Test
    void anExpiredHoldCannotBeExtended() {
        ReserveOutcome.Held h = held(engine.reserve(match, alice, List.of(76), null).block());
        clock.advance(Duration.ofMinutes(9));
        assertThat(engine.extend(match, alice, h.holdId()).block()).isInstanceOf(ExtendOutcome.NotFound.class);
    }

    @Test
    void theSameIdempotencyKeyGivesTheSameHold() {
        ReserveOutcome.Held first = held(engine.reserve(match, alice, List.of(80, 81), "key-1").block());
        ReserveOutcome.Held again = held(engine.reserve(match, alice, List.of(80, 81), "key-1").block());
        assertThat(again.holdId()).isEqualTo(first.holdId());
        assertThat(again.replayed()).isTrue();
        assertThat(first.replayed()).isFalse();
    }

    @Test
    void everyChangeIsWrittenToTheDeltaStream() {
        held(engine.reserve(match, alice, List.of(90, 91), null).block());
        Long entries = redis.opsForStream().size("deltas:{" + match + "}").block();
        assertThat(entries).isEqualTo(2);
    }
}
