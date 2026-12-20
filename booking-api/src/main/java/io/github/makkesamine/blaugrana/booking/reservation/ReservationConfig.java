package io.github.makkesamine.blaugrana.booking.reservation;

import io.github.makkesamine.blaugrana.stadium.StadiumLayout;
import io.github.makkesamine.blaugrana.stadium.StadiumSpec;
import java.time.Clock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

@Configuration
@EnableConfigurationProperties(ReservationProperties.class)
public class ReservationConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    LuaScripts luaScripts() {
        return LuaScripts.standard();
    }

    /** Seat ids run from 1 to the number of seats of the venue (same order as the database seed). */
    @Bean
    int seatCount() {
        return StadiumLayout.generate(StadiumSpec.loadDefault()).size();
    }

    @Bean
    ReservationEngine reservationEngine(
            ReactiveStringRedisTemplate redis, ReservationProperties props, Clock clock, LuaScripts scripts, int seatCount) {
        return new ReservationEngine(redis, props, clock, scripts, seatCount);
    }

    @Bean
    io.github.makkesamine.blaugrana.booking.seats.SeatFeedService seatFeedService(ReactiveStringRedisTemplate redis, int seatCount,
            @org.springframework.beans.factory.annotation.Value("${blaugrana.seats.heartbeat:PT15S}") java.time.Duration heartbeat) {
        return new io.github.makkesamine.blaugrana.booking.seats.SeatFeedService(redis, seatCount, heartbeat);
    }

    @Bean
    ExpirySweeper expirySweeper(ReactiveStringRedisTemplate redis, ReservationEngine engine, ReservationProperties props) {
        return new ExpirySweeper(redis, engine, props);
    }

    @Bean
    SweeperStarter sweeperStarter(ExpirySweeper sweeper, ReservationProperties props) {
        return new SweeperStarter(sweeper, props);
    }

    static class SweeperStarter {
        private final ExpirySweeper sweeper;
        private final ReservationProperties props;

        SweeperStarter(ExpirySweeper sweeper, ReservationProperties props) {
            this.sweeper = sweeper;
            this.props = props;
        }

        @EventListener(ApplicationReadyEvent.class)
        void onReady() {
            if (props.sweeper().enabled()) {
                sweeper.start();
            }
        }
    }
}
