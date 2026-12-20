package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Writes order events to the outbox, in the caller's transaction. A relay publishes them to Kafka later. */
@Component
public class OrderEvents {

    private final DatabaseClient db;

    public OrderEvents(DatabaseClient db) {
        this.db = db;
    }

    public Mono<Void> record(String type, UUID orderId, long matchId, UUID userId, List<Integer> seatIds, int totalCents) {
        // eventId is the outbox id, only known after the insert: the payload is completed by the relay.
        String payload = new OrderEvent(0, type, orderId, matchId, userId, seatIds, totalCents).toJson();
        return db.sql("INSERT INTO outbox (aggregate, aggregate_id, type, payload) VALUES ('order', :id, :t, CAST(:p AS jsonb))")
                .bind("id", orderId.toString()).bind("t", type).bind("p", payload).fetch().rowsUpdated().then();
    }
}
