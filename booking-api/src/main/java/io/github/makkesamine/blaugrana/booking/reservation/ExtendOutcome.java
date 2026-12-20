package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Instant;

public sealed interface ExtendOutcome {
    record Extended(Instant expiresAt) implements ExtendOutcome {}

    /** The hold does not exist, is not yours, or has already expired. */
    record NotFound() implements ExtendOutcome {}

    record AlreadyExtended() implements ExtendOutcome {}
}
