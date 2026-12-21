package io.github.makkesamine.blaugrana.booking.order;

import java.util.List;
import java.util.UUID;

public record OrderView(UUID id, long matchId, String status, int totalCents, int discountCents, List<Item> items, boolean replayed) {
    public record Item(int seatId, int priceCents) {}

    OrderView replay() {
        return new OrderView(id, matchId, status, totalCents, discountCents, items, true);
    }
}
