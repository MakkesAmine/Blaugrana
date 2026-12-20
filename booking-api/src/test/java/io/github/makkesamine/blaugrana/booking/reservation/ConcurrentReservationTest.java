package io.github.makkesamine.blaugrana.booking.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.RedisContainerSupport;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Flux;

class ConcurrentReservationTest extends RedisContainerSupport {

    static ReservationEngine engine;

    @BeforeAll
    static void connect() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        engine = new ReservationEngine(new ReactiveStringRedisTemplate(factory),
                new ReservationProperties(Duration.ofMinutes(8), 6, Duration.ofMinutes(4), 500, null),
                Clock.systemUTC(), LuaScripts.standard(), 104_123);
    }

    /** 500 people fight for the same 20 seats: exactly 20 win, each seat has one holder. 50 times in a row. */
    @Test
    void fiveHundredBuyersShareTwentySeatsFiftyTimes() {
        for (int run = 0; run < 50; run++) {
            long match = 9000 + run;
            List<ReserveOutcome> outcomes = Flux.range(0, 500)
                    .flatMap(i -> engine.reserve(match, UUID.randomUUID(), List.of(1 + (i % 20)), null), 500)
                    .collectList().block();
            long winners = outcomes.stream().filter(o -> o instanceof ReserveOutcome.Held).count();
            long refused = outcomes.stream().filter(o -> o instanceof ReserveOutcome.Conflict).count();
            assertThat(winners).as("run %d winners", run).isEqualTo(20);
            assertThat(refused).as("run %d refused", run).isEqualTo(480);
            for (int seat = 1; seat <= 20; seat++) {
                assertThat(engine.seatState(match, seat).block()).as("run %d seat %d", run, seat).isEqualTo(1);
            }
            assertThat(engine.seatState(match, 21).block()).isZero();
        }
    }
}
