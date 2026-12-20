package io.github.makkesamine.blaugrana.common;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** The message published to Kafka for an order change. {@code eventId} is the outbox row id: stable on replay. */
public record OrderEvent(long eventId, String type, UUID orderId, long matchId, UUID userId, List<Integer> seatIds, int totalCents) {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    public String toJson() {
        return MAPPER.writeValueAsString(this);
    }

    public static OrderEvent fromJson(String json) {
        return MAPPER.readValue(json, OrderEvent.class);
    }
}
