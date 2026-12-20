package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings of the reservation engine. */
@ConfigurationProperties("blaugrana.reservation")
public record ReservationProperties(Duration holdTtl, int maxSeats, Duration extension, int sweepBatch, Sweeper sweeper) {

    public record Sweeper(boolean enabled, Duration interval, Duration lockTtl) {}

    public ReservationProperties {
        holdTtl = holdTtl == null ? Duration.ofMinutes(8) : holdTtl;
        maxSeats = maxSeats == 0 ? 6 : maxSeats;
        extension = extension == null ? Duration.ofMinutes(4) : extension;
        sweepBatch = sweepBatch == 0 ? 500 : sweepBatch;
        sweeper = sweeper == null ? new Sweeper(true, Duration.ofMillis(500), Duration.ofSeconds(2)) : sweeper;
    }
}
