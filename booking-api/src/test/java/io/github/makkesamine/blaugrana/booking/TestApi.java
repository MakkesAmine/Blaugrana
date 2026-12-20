package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.common.WebhookSignature;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Small helpers that call the API the way a browser would. */
public final class TestApi {

    public record User(String token, UUID id) {}

    private final WebTestClient client;
    private final String webhookSecret;

    public TestApi(WebTestClient client, String webhookSecret) {
        this.client = client;
        this.webhookSecret = webhookSecret;
    }

    @SuppressWarnings("unchecked")
    public User register() {
        Map<String, Object> body = client.post().uri("/api/auth/register")
                .bodyValue(Map.of("email", "user-" + UUID.randomUUID() + "@example.com", "password", "a-long-test-password"))
                .exchange().expectStatus().isCreated().returnResult(Map.class).getResponseBody().blockFirst();
        return new User((String) body.get("accessToken"), UUID.fromString((String) body.get("userId")));
    }

    public WebTestClient.ResponseSpec hold(User u, long match, int... seats) {
        return client.post().uri("/api/matches/{m}/holds", match).header("Authorization", "Bearer " + u.token())
                .bodyValue(Map.of("seatIds", java.util.Arrays.stream(seats).boxed().toList())).exchange();
    }

    @SuppressWarnings("unchecked")
    public String holdId(User u, long match, int... seats) {
        Map<String, Object> body = hold(u, match, seats).expectStatus().isCreated().returnResult(Map.class).getResponseBody().blockFirst();
        return (String) body.get("holdId");
    }

    public WebTestClient.ResponseSpec order(User u, long match, String holdId, String key) {
        WebTestClient.RequestBodySpec req = client.post().uri("/api/orders").header("Authorization", "Bearer " + u.token());
        if (key != null) req = (WebTestClient.RequestBodySpec) req.header("Idempotency-Key", key);
        return req.bodyValue(Map.of("matchId", match, "holdId", holdId)).exchange();
    }

    @SuppressWarnings("unchecked")
    public UUID orderId(User u, long match, String holdId) {
        Map<String, Object> body = order(u, match, holdId, null).expectStatus().isCreated().returnResult(Map.class).getResponseBody().blockFirst();
        return UUID.fromString((String) body.get("id"));
    }

    public WebTestClient.ResponseSpec getOrder(User u, UUID orderId) {
        return client.get().uri("/api/orders/{o}", orderId).header("Authorization", "Bearer " + u.token()).exchange();
    }

    public String webhookBody(String eventId, String paymentRef, UUID orderId, int amount, String status) {
        return "{\"eventId\":\"" + eventId + "\",\"paymentRef\":\"" + paymentRef + "\",\"orderId\":\"" + orderId
                + "\",\"amountCents\":" + amount + ",\"status\":\"" + status + "\"}";
    }

    public WebTestClient.ResponseSpec webhook(String body, Instant signedAt, String secret) {
        return client.post().uri("/internal/payments/webhook").header("X-Signature", WebhookSignature.sign(secret, signedAt, body))
                .header("Content-Type", "application/json").bodyValue(body).exchange();
    }

    public WebTestClient.ResponseSpec webhook(String body) {
        return webhook(body, Instant.now(), webhookSecret);
    }

    public static List<Integer> seats(int... s) {
        return java.util.Arrays.stream(s).boxed().toList();
    }
}
