package io.github.makkesamine.blaugrana.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CommonTest {

    private static final String SECRET = "test-secret-test-secret-test-secret";
    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");

    @Test
    void aSignedWebhookIsAccepted() {
        String body = "{\"x\":1}";
        assertThat(WebhookSignature.verify(SECRET, WebhookSignature.sign(SECRET, NOW, body), body, NOW.plusSeconds(10))).isTrue();
    }

    @Test
    void aForgedOrModifiedWebhookIsRefused() {
        String header = WebhookSignature.sign(SECRET, NOW, "{\"x\":1}");
        assertThat(WebhookSignature.verify(SECRET, header, "{\"x\":2}", NOW)).isFalse();
        assertThat(WebhookSignature.verify("other-secret-other-secret-other-1", header, "{\"x\":1}", NOW)).isFalse();
        assertThat(WebhookSignature.verify(SECRET, "t=1,v1=00", "{}", NOW)).isFalse();
        assertThat(WebhookSignature.verify(SECRET, null, "{}", NOW)).isFalse();
        assertThat(WebhookSignature.verify(SECRET, "garbage", "{}", NOW)).isFalse();
    }

    @Test
    void anOldWebhookIsRefusedEvenWithAValidSignature() {
        String body = "{}";
        String header = WebhookSignature.sign(SECRET, NOW, body);
        assertThat(WebhookSignature.verify(SECRET, header, body, NOW.plusSeconds(60 * 6))).isFalse();
    }

    @Test
    void aQrTokenVerifiesWithThePublicKeyAndNotWhenForgedOrAltered() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("Ed25519");
        KeyPair pair = gen.generateKeyPair();
        KeyPair other = gen.generateKeyPair();
        var payload = new QrToken.Payload(UUID.randomUUID().toString(), 3, 42, "nonce-1");
        String token = QrToken.create(pair.getPrivate(), payload);
        assertThat(QrToken.verify(pair.getPublic(), token)).contains(payload);
        assertThat(QrToken.verify(other.getPublic(), token)).isEmpty();
        String[] parts = token.split("\\.");
        assertThat(QrToken.verify(pair.getPublic(), parts[0] + "A." + parts[1])).isEmpty();
        assertThat(QrToken.verify(pair.getPublic(), "not a token")).isEmpty();
    }

    @Test
    void anOrderEventSurvivesJson() {
        var e = new OrderEvent(7, "order.paid", UUID.randomUUID(), 1, UUID.randomUUID(), List.of(1, 2), 30000);
        assertThat(OrderEvent.fromJson(e.toJson())).isEqualTo(e);
    }
}
