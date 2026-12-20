package io.github.makkesamine.blaugrana.booking.reservation;

import java.util.List;

/** One step of a random scenario: users 0..3 fight for seats 1..10. */
public sealed interface Op {
    record Reserve(int user, List<Integer> seats, Integer idemKey) implements Op {}
    record Release(int user, int pick) implements Op {}
    record Extend(int user, int pick) implements Op {}
    record Advance(int seconds) implements Op {}
    record Sweep() implements Op {}
}
