package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Instant;
import java.util.List;

/** The result of a reservation request. */
public sealed interface ReserveOutcome {

    /** The seats are held. {@code replayed} is true when an earlier identical request answered. */
    record Held(String holdId, Instant expiresAt, boolean replayed) implements ReserveOutcome {}

    /** Some seats are not free: nothing was held. */
    record Conflict(List<Integer> refusedSeats) implements ReserveOutcome {}

    /** The request itself is wrong (too many seats, duplicates, unknown seat). */
    record Invalid(String reason) implements ReserveOutcome {}
}
