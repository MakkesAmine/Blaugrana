package io.github.makkesamine.blaugrana.booking;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.queue.WaitingRoom;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import io.github.makkesamine.blaugrana.common.QrToken;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Cancellation, history, forgotten password, account closing, gate control, waiting room, phases. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "blaugrana.test-mailbox=true")
@AutoConfigureWebTestClient(timeout = "PT60S")
@Import(FeaturesIT.Config.class)
class FeaturesIT extends FullInfraSupport {

    static final class FakeGateway implements PaymentGateway {
        final List<String> refunds = new CopyOnWriteArrayList<>();
        @Override public Mono<Void> requestPayment(String ref, UUID orderId, int amount, String scenario) { return Mono.empty(); }
        @Override public Mono<Void> refund(String ref) { refunds.add(ref); return Mono.empty(); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary FakeGateway featuresGateway() { return new FakeGateway(); }
    }

    static final KeyPair KEYS = newKeys();
    static final String ADMIN = "admin-" + UUID.randomUUID() + "@example.com";

    private static KeyPair newKeys() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void features(DynamicPropertyRegistry r) {
        r.add("blaugrana.roles.admins", () -> ADMIN);
        r.add("blaugrana.qr.public-key", () -> Base64.getEncoder().encodeToString(KEYS.getPublic().getEncoded()));
    }

    @Autowired WebTestClient client;
    @Autowired DatabaseClient db;
    @Autowired ReservationEngine engine;
    @Autowired WaitingRoom room;
    @Autowired FakeGateway gateway;

    TestApi api;
    static final String PASSWORD = "a-long-test-password";

    @BeforeEach
    void setUp() {
        api = new TestApi(client, WEBHOOK_SECRET);
    }

    private WebTestClient.ResponseSpec call(HttpMethod method, TestApi.User user, Object body, String uri, Object... vars) {
        var spec = client.method(method).uri(uri, vars);
        if (user != null) spec.header("Authorization", "Bearer " + user.token());
        return body == null ? spec.exchange() : spec.bodyValue(body).exchange();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(WebTestClient.ResponseSpec r) {
        return r.expectStatus().is2xxSuccessful().returnResult(Map.class).getResponseBody().blockFirst();
    }

    private <T> T one(Class<T> type, String sql, Object bind) {
        return db.sql(sql).bind(0, bind).map(r -> r.get(0, type)).one().block();
    }

    private UUID paidOrder(TestApi.User user, long match, int... seats) {
        UUID order = api.orderId(user, match, api.holdId(user, match, seats));
        int total = one(Integer.class, "SELECT total_cents FROM orders WHERE id = $1", order);
        String ref = one(String.class, "SELECT provider_ref FROM payment WHERE order_id = $1", order);
        api.webhook(api.webhookBody("evt-" + UUID.randomUUID(), ref, order, total, "SUCCEEDED")).expectStatus().isOk();
        return order;
    }

    @SuppressWarnings("unchecked")
    private TestApi.User account(String email) {
        Map<String, Object> body = json(call(HttpMethod.POST, null, Map.of("email", email, "password", PASSWORD), "/api/auth/register"));
        return new TestApi.User((String) body.get("accessToken"), UUID.fromString((String) body.get("userId")));
    }

    private TestApi.User admin() {
        var spec = call(HttpMethod.POST, null, Map.of("email", ADMIN, "password", PASSWORD), "/api/auth/register")
                .returnResult(Map.class);
        Map<?, ?> body = spec.getStatus().is2xxSuccessful() ? spec.getResponseBody().blockFirst()
                : json(call(HttpMethod.POST, null, Map.of("email", ADMIN, "password", PASSWORD), "/api/auth/login"));
        return new TestApi.User((String) body.get("accessToken"), UUID.fromString((String) body.get("userId")));
    }

    private long matchStartingIn(TestApi.User admin, int hours) {
        Map<String, Object> made = json(call(HttpMethod.POST, admin, Map.of("home", "Blaugrana", "away", "Tonight FC",
                "kickoff", OffsetDateTime.now().plusHours(hours).toString(), "saleOpensAt", OffsetDateTime.now().minusDays(1).toString(),
                "demandClass", "STANDARD"), "/api/admin/matches"));
        return ((Number) made.get("id")).longValue();
    }

    @Test
    void aCancelledSeatIsRefundedAndCanBeSoldAgain() {
        var alice = api.register();
        UUID order = paidOrder(alice, 3, 201, 202);
        call(HttpMethod.POST, api.register(), null, "/api/orders/{id}/cancel", order).expectStatus().isNotFound(); // not the owner
        call(HttpMethod.POST, alice, null, "/api/orders/{id}/cancel", order).expectStatus().isOk();
        call(HttpMethod.POST, alice, null, "/api/orders/{id}/cancel", order).expectStatus().isOk(); // twice changes nothing

        String ref = one(String.class, "SELECT provider_ref FROM payment WHERE order_id = $1", order);
        assertThat(gateway.refunds).filteredOn(ref::equals).hasSize(1);
        assertThat(engine.seatState(3, 201).block()).isZero();
        assertThat(one(String.class, "SELECT status FROM payment WHERE order_id = $1", order)).isEqualTo("REFUNDED");
        UUID again = paidOrder(api.register(), 3, 201);
        assertThat(one(String.class, "SELECT status FROM orders WHERE id = $1", again)).isEqualTo("PAID");
    }

    @Test
    void anUnpaidOrderCanBeCancelledAndALatePaymentIsRefunded() {
        var alice = api.register();
        UUID order = api.orderId(alice, 3, api.holdId(alice, 3, 211));
        call(HttpMethod.POST, alice, null, "/api/orders/{id}/cancel", order).expectStatus().isOk();
        assertThat(engine.seatState(3, 211).block()).isZero();
        String ref = one(String.class, "SELECT provider_ref FROM payment WHERE order_id = $1", order);
        int total = one(Integer.class, "SELECT total_cents FROM orders WHERE id = $1", order);
        api.webhook(api.webhookBody("late-" + UUID.randomUUID(), ref, order, total, "SUCCEEDED"))
                .expectBody().jsonPath("$.result").isEqualTo("REFUNDED");
        assertThat(one(Long.class, "SELECT count(*) FROM ticket WHERE order_id = $1", order)).isZero();
    }

    @Test
    void choosingOtherSeatsWhilePayingKeepsTheSeatsBeingPaid() {
        var alice = api.register();
        api.orderId(alice, 3, api.holdId(alice, 3, 241));
        api.holdId(alice, 3, 242); // another choice while the first payment is still pending
        assertThat(engine.seatState(3, 241).block()).isEqualTo(1);
        api.hold(api.register(), 3, 241).expectStatus().isEqualTo(409);
    }

    @Test
    void theHistoryIsPagedNewestFirst() {
        var alice = api.register();
        for (int seat = 221; seat <= 223; seat++) paidOrder(alice, 4, seat);
        Map<String, Object> first = json(call(HttpMethod.GET, alice, null, "/api/me/orders?limit=2"));
        assertThat((List<?>) first.get("items")).hasSize(2);
        Map<String, Object> second = json(call(HttpMethod.GET, alice, null, "/api/me/orders?limit=2&cursor={c}", first.get("next")));
        assertThat((List<?>) second.get("items")).hasSize(1);
        assertThat(second.get("next")).isNull();
        assertThat((List<?>) json(call(HttpMethod.GET, api.register(), null, "/api/me/orders")).get("items")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aForgottenPasswordIsResetOnceAndEndsTheSessions() {
        String email = "forgot-" + UUID.randomUUID() + "@example.com";
        account(email);
        call(HttpMethod.POST, null, Map.of("email", "nobody-" + UUID.randomUUID() + "@example.com"), "/api/auth/forgot").expectStatus().isAccepted();
        call(HttpMethod.POST, null, Map.of("email", email), "/api/auth/forgot").expectStatus().isAccepted();
        List<Map<String, String>> mails = client.get().uri("/api/dev/mail?email={e}", email).exchange().expectStatus().isOk()
                .returnResult(new org.springframework.core.ParameterizedTypeReference<List<Map<String, String>>>() {}).getResponseBody().blockFirst();
        String token = mails.get(0).get("body").split("token=")[1];
        var change = Map.of("token", token, "password", "another-long-password");
        call(HttpMethod.POST, null, change, "/api/auth/reset").expectStatus().isNoContent();
        call(HttpMethod.POST, null, change, "/api/auth/reset").expectStatus().isBadRequest();
        call(HttpMethod.POST, null, Map.of("email", email, "password", PASSWORD), "/api/auth/login").expectStatus().isUnauthorized();
        call(HttpMethod.POST, null, Map.of("email", email, "password", "another-long-password"), "/api/auth/login").expectStatus().isOk();
        assertThat(one(Long.class, "SELECT count(*) FROM refresh_token t JOIN app_user u ON u.id = t.user_id WHERE u.email = $1 AND t.revoked_at IS NULL", email))
                .isEqualTo(1); // only the session opened just now
    }

    @Test
    void closingAnAccountRefundsAndAnonymises() {
        String email = "leaving-" + UUID.randomUUID() + "@example.com";
        var user = account(email);
        UUID order = paidOrder(user, 4, 231);
        call(HttpMethod.DELETE, user, Map.of("password", "wrong-password-here"), "/api/me").expectStatus().isForbidden();
        call(HttpMethod.DELETE, user, Map.of("password", PASSWORD), "/api/me").expectStatus().isNoContent();
        assertThat(one(String.class, "SELECT status FROM orders WHERE id = $1", order)).isEqualTo("CANCELED");
        assertThat(one(Long.class, "SELECT count(*) FROM app_user WHERE email = $1", email)).isZero();
        assertThat(engine.seatState(4, 231).block()).isZero();
        call(HttpMethod.POST, null, Map.of("email", email, "password", PASSWORD), "/api/auth/login").expectStatus().isUnauthorized();
    }

    @Test
    void aTicketOpensTheGateExactlyOnce() {
        var boss = admin();
        long tonight = matchStartingIn(boss, 1);
        var alice = api.register();
        UUID order = paidOrder(alice, tonight, 301);
        var ticket = db.sql("SELECT id, qr_nonce FROM ticket WHERE order_id = $1").bind(0, order)
                .map(r -> new String[] {r.get("id", UUID.class).toString(), r.get("qr_nonce", String.class)}).one().block();
        String qr = QrToken.create(KEYS.getPrivate(), new QrToken.Payload(ticket[0], tonight, 301, ticket[1]));

        call(HttpMethod.POST, alice, Map.of("token", qr), "/api/gate/scan").expectStatus().isForbidden(); // not a steward
        List<String> verdicts = Flux.range(0, 20).flatMap(i -> Mono.fromSupplier(
                () -> (String) json(call(HttpMethod.POST, boss, Map.of("token", qr), "/api/gate/scan")).get("result"))
                .subscribeOn(Schedulers.boundedElastic()), 20).collectList().block();
        assertThat(verdicts).filteredOn("ADMITTED"::equals).hasSize(1);
        assertThat(verdicts).filteredOn("ALREADY_USED"::equals).hasSize(19);
        String forged = qr.substring(0, qr.length() - 6) + "AAAAAA";
        assertThat(json(call(HttpMethod.POST, boss, Map.of("token", forged), "/api/gate/scan")).get("result")).isEqualTo("INVALID");
        // used at the gate: no refund, and too close to kickoff anyway
        call(HttpMethod.POST, alice, null, "/api/orders/{id}/cancel", order).expectStatus().isEqualTo(409);
    }

    @Test
    void aWaitingRoomLetsPeopleInByBatch() {
        var boss = admin();
        long match = matchStartingIn(boss, 72);
        call(HttpMethod.PUT, boss, Map.of("mode", "GATHERING"), "/api/admin/matches/{id}/queue", match).expectStatus().isNoContent();
        var alice = api.register();
        api.hold(alice, match, 401).expectStatus().isForbidden().expectBody().jsonPath("$.error").isEqualTo("QUEUE_REQUIRED");
        Map<String, Object> place = json(call(HttpMethod.POST, alice, null, "/api/matches/{m}/queue", match));
        assertThat(place.get("state")).isEqualTo("WAITING");
        assertThat(place.get("position")).isEqualTo(1);
        assertThat(place.get("waiting")).isEqualTo(1);
        call(HttpMethod.PUT, boss, Map.of("mode", "ADMITTING"), "/api/admin/matches/{id}/queue", match).expectStatus().isNoContent();
        room.admit(match).block();
        assertThat(json(call(HttpMethod.POST, alice, null, "/api/matches/{m}/queue", match)).get("state")).isEqualTo("ADMITTED");
        api.hold(alice, match, 401).expectStatus().isCreated();
        // the database is shared with the other tests: leave no queue behind
        call(HttpMethod.PUT, boss, Map.of("mode", "OFF"), "/api/admin/matches/{id}/queue", match).expectStatus().isNoContent();
    }

    @Test
    void closedSectorsCannotBeReservedAndASoldSectorCannotBeClosed() {
        var boss = admin();
        long match = matchStartingIn(boss, 96);
        int upper = one(Integer.class, "SELECT min(id) FROM seat WHERE tier = $1", "UPPER");
        call(HttpMethod.PUT, boss, Map.of("preset", "TIERS_1_2"), "/api/admin/matches/{id}/closures", match).expectStatus().isNoContent();
        assertThat(engine.seatState(match, upper).block()).isEqualTo(3);
        api.hold(api.register(), match, upper).expectStatus().isEqualTo(409);
        call(HttpMethod.PUT, boss, Map.of("preset", "FULL"), "/api/admin/matches/{id}/closures", match).expectStatus().isNoContent();
        assertThat(engine.seatState(match, upper).block()).isZero();
        paidOrder(api.register(), match, upper);
        call(HttpMethod.PUT, boss, Map.of("preset", "TIERS_1_2"), "/api/admin/matches/{id}/closures", match).expectStatus().isEqualTo(409);
        assertThat(engine.seatState(match, upper + 1).block()).isZero(); // nothing was half closed
    }
}
