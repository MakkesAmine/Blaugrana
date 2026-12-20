package io.github.makkesamine.blaugrana.booking.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.RedisContainerSupport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

class ExpirySweeperTest extends RedisContainerSupport {

    static ReactiveStringRedisTemplate redis;
    static ReservationEngine engine;
    static ExpirySweeper sweeper;

    @BeforeAll
    static void start() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        redis = new ReactiveStringRedisTemplate(factory);
        ReservationProperties props = new ReservationProperties(Duration.ofMillis(300), 6, Duration.ofMinutes(4), 500,
                new ReservationProperties.Sweeper(true, Duration.ofMillis(100), Duration.ofSeconds(2)));
        engine = new ReservationEngine(redis, props, Clock.systemUTC(), LuaScripts.standard(), 104_123);
        sweeper = new ExpirySweeper(redis, engine, props);
        sweeper.start();
    }

    @AfterAll
    static void stop() {
        sweeper.stop();
    }

    @Test
    void anExpiredSeatBecomesFreeInUnderOneSecondWithoutRedisNotifications() throws Exception {
        // Redis expiry notifications are off (the default), so only the sweeper can free the seat.
        var config = REDIS.execInContainer("redis-cli", "CONFIG", "GET", "notify-keyspace-events");
        assertThat(config.getStdout().trim().split("\\s+")).hasSize(1).containsExactly("notify-keyspace-events");

        long match = 8001;
        var held = (ReserveOutcome.Held) engine.reserve(match, UUID.randomUUID(), List.of(100), null).block();
        long freedAt = -1;
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            if (engine.seatState(match, 100).block() == 0) {
                freedAt = System.currentTimeMillis();
                break;
            }
            Thread.sleep(10);
        }
        assertThat(freedAt).as("the seat was freed").isPositive();
        long delay = freedAt - held.expiresAt().toEpochMilli();
        System.out.println("EXPIRY_TO_FREE_MILLIS=" + delay);
        assertThat(delay).isBetween(0L, 1000L);
    }

    @Test
    void onlyOneInstanceSweepsAMatchAtATime() {
        long match = 8002;
        // another instance holds the lock
        redis.opsForValue().setIfAbsent("sweeper:lock:{" + match + "}", "other-instance", Duration.ofSeconds(5)).block();
        assertThat(sweeper.sweepIfLeader(match).block()).isNull();
        redis.delete("sweeper:lock:{" + match + "}").block();
        assertThat(sweeper.sweepIfLeader(match).block()).isEqualTo(0L);
    }
}
