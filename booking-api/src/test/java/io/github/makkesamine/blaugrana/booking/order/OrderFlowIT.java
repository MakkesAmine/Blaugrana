package io.github.makkesamine.blaugrana.booking.order;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import io.github.makkesamine.blaugrana.booking.TestApi;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(OrderFlowIT.Config.class)
class OrderFlowIT extends FullInfraSupport {

    static class FakeGateway implements PaymentGateway {
        final List<String> payments = new CopyOnWriteArrayList<>();
        final List<String> refunds = new CopyOnWriteArrayList<>();
        @Override public Mono<Void> requestPayment(String ref, UUID orderId, int amount, String scenario) { payments.add(ref); return Mono.empty(); }
        @Override public Mono<Void> refund(String ref) { refunds.add(ref); return Mono.empty(); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary FakeGateway fakeGateway() { return new FakeGateway(); }
    }

    static final long MATCH = 2;

    @Autowired WebTestClient client;
    @Autowired DatabaseClient db;
    @Autowired TransactionalOperator tx;
    @Autowired ReservationEngine engine;
    @Autowired ReactiveStringRedisTemplate redis;
    @Autowired FakeGateway gateway;
    @Autowired MeterRegistry meters;
    @Autowired OrderEvents events;
    @Autowired io.github.makkesamine.blaugrana.booking.pass.SeasonPassService passes;

    TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(client, WEBHOOK_SECRET);
    }

    private String paymentRef(UUID order) {
        return db.sql("SELECT provider_ref FROM payment WHERE order_id = :o").bind("o", order).map(r -> r.get("provider_ref", String.class)).one().block();
    }

    private int total(UUID order) {
        return db.sql("SELECT total_cents FROM orders WHERE id = :o").bind("o", order).map(r -> r.get("total_cents", Integer.class)).one().block();
    }

    private long count(String sql, Object... binds) {
        var spec = db.sql(sql);
        for (int i = 0; i < binds.length; i++) spec = spec.bind(i, binds[i]);
        return spec.map(r -> r.get(0, Long.class)).one().block();
    }

    private String pay(UUID order, String eventId, String status, int amount) {
        return api.webhookBody(eventId, paymentRef(order), order, amount, status);
    }

    @Test
    void aPaidOrderGivesTicketsAndSoldSeats() {
        var alice = api.register();
        String hold = api.holdId(alice, MATCH, 101, 102);
        UUID order = api.orderId(alice, MATCH, hold);
        assertThat(gateway.payments).contains(paymentRef(order));
        api.webhook(pay(order, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(order))).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("PAID");

        api.getOrder(alice, order).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("PAID").jsonPath("$.items.length()").isEqualTo(2);
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", order)).isEqualTo(2);
        assertThat(engine.seatState(MATCH, 101).block()).isEqualTo(2);
        assertThat(engine.seatState(MATCH, 102).block()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM outbox WHERE aggregate_id = $1 AND type = 'order.paid'", order.toString())).isEqualTo(1);
        client.get().uri("/api/me/tickets").header("Authorization", "Bearer " + alice.token()).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.length()").isEqualTo(2);
        // a sold seat can never be held again
        api.hold(api.register(), MATCH, 101).expectStatus().isEqualTo(409);
    }

    @Test
    void aWebhookSentTwiceIsProcessedOnce() {
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 111));
        String body = pay(order, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(order));
        api.webhook(body).expectBody().jsonPath("$.result").isEqualTo("PAID");
        api.webhook(body).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("DUPLICATE");
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", order)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox WHERE aggregate_id = $1 AND type = 'order.paid'", order.toString())).isEqualTo(1);
    }

    @Test
    void aForgedTamperedOrOldWebhookIsRefusedAndChangesNothing() {
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 121));
        String body = pay(order, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(order));
        api.webhook(body, Instant.now(), "another-secret-another-secret-123456").expectStatus().isUnauthorized();
        api.webhook(body, Instant.now().minus(Duration.ofMinutes(10)), WEBHOOK_SECRET).expectStatus().isUnauthorized();
        client.post().uri("/internal/payments/webhook").header("X-Signature", "t=1,v1=00").bodyValue(body).exchange().expectStatus().isUnauthorized();
        client.post().uri("/internal/payments/webhook").bodyValue(body).exchange().expectStatus().isUnauthorized();
        api.getOrder(alice, order).expectBody().jsonPath("$.status").isEqualTo("CREATED");
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", order)).isZero();
        // a body signed correctly, then altered on the way (the amount is lowered)
        String altered = pay(order, "evt-x", "SUCCEEDED", 1);
        client.post().uri("/internal/payments/webhook")
                .header("X-Signature", io.github.makkesamine.blaugrana.common.WebhookSignature.sign(WEBHOOK_SECRET, Instant.now(), body))
                .bodyValue(altered).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void aFailedPaymentFailsTheOrderAndFreesTheSeats() {
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 131));
        api.webhook(pay(order, "evt-" + UUID.randomUUID(), "FAILED", total(order))).expectBody().jsonPath("$.result").isEqualTo("FAILED");
        api.getOrder(alice, order).expectBody().jsonPath("$.status").isEqualTo("FAILED");
        assertThat(engine.seatState(MATCH, 131).block()).isZero();
        api.hold(api.register(), MATCH, 131).expectStatus().isCreated();
    }

    @Test
    void aPaymentForTheWrongAmountIsNotAccepted() {
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 141));
        api.webhook(pay(order, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(order) - 100)).expectBody().jsonPath("$.result").isEqualTo("FAILED");
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", order)).isZero();
    }

    /** Redis is emptied in the middle of a purchase: the database must still refuse the second sale of the seat. */
    @Test
    void whenRedisForgetsAHoldTheDatabaseStillRefusesTheSecondSaleAndTheFirstPaymentIsRefunded() {
        var alice = api.register();
        var bob = api.register();
        UUID aliceOrder = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 151));
        // Redis loses everything: it no longer knows Alice holds seat 151
        redis.execute(conn -> conn.serverCommands().flushAll()).blockLast();
        // Bob takes the seat that Alice is paying for, and pays first
        UUID bobOrder = api.orderId(bob, MATCH, api.holdId(bob, MATCH, 151));
        api.webhook(pay(bobOrder, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(bobOrder))).expectBody().jsonPath("$.result").isEqualTo("PAID");
        double before = meters.get("blaugrana.double_sale.prevented").counter().count();
        // Alice's payment arrives: the ticket insert hits the unique (match, seat) constraint
        api.webhook(pay(aliceOrder, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(aliceOrder))).expectStatus().isOk()
                .expectBody().jsonPath("$.result").isEqualTo("CONFLICT");

        assertThat(count("SELECT count(*) FROM ticket WHERE match_id = 2 AND seat_id = 151")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", aliceOrder)).isZero();
        api.getOrder(alice, aliceOrder).expectBody().jsonPath("$.status").isEqualTo("FAILED");
        assertThat(db.sql("SELECT status FROM payment WHERE order_id = :o").bind("o", aliceOrder).map(r -> r.get("status", String.class)).one().block())
                .isEqualTo("REFUNDED");
        assertThat(gateway.refunds).contains(paymentRef(aliceOrder));
        assertThat(meters.get("blaugrana.double_sale.prevented").counter().count()).isEqualTo(before + 1);
        assertThat(engine.seatState(MATCH, 151).block()).isEqualTo(2);
    }

    @Test
    void aPaymentThatArrivesAfterTheOrderExpiredIsRefunded() {
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 161));
        new OrderMaintenance(db, tx, engine, events, Duration.ZERO, passes).expireStaleOrders().block();
        api.getOrder(alice, order).expectBody().jsonPath("$.status").isEqualTo("EXPIRED");
        assertThat(engine.seatState(MATCH, 161).block()).isZero();
        api.webhook(pay(order, "evt-" + UUID.randomUUID(), "SUCCEEDED", total(order))).expectBody().jsonPath("$.result").isEqualTo("REFUNDED");
        assertThat(count("SELECT count(*) FROM ticket WHERE order_id = $1", order)).isZero();
        assertThat(gateway.refunds).contains(paymentRef(order));
    }

    @Test
    void creatingTheSameOrderTwiceWithOneKeyGivesTheSameOrder() {
        var alice = api.register();
        String hold = api.holdId(alice, MATCH, 171);
        client.post().uri("/api/orders").header("Authorization", "Bearer " + alice.token()).header("Idempotency-Key", "same")
                .bodyValue(Map.of("matchId", MATCH, "holdId", hold)).exchange().expectStatus().isCreated();
        client.post().uri("/api/orders").header("Authorization", "Bearer " + alice.token()).header("Idempotency-Key", "same")
                .bodyValue(Map.of("matchId", MATCH, "holdId", hold)).exchange().expectStatus().isOk().expectBody().jsonPath("$.replayed").isEqualTo(true);
        // one reservation gives one order: the same seats cannot be charged twice under another key
        api.order(alice, MATCH, hold, "another").expectStatus().isEqualTo(409);
        assertThat(count("SELECT count(*) FROM orders WHERE user_id = $1", alice.id())).isEqualTo(1);
    }

    @Test
    void usersNeverSeeOrActOnEachOthersOrders() {
        var alice = api.register();
        var bob = api.register();
        String hold = api.holdId(alice, MATCH, 181);
        UUID order = api.orderId(alice, MATCH, hold);
        api.getOrder(bob, order).expectStatus().isNotFound();
        api.order(bob, MATCH, hold, null).expectStatus().isEqualTo(409); // Alice's hold looks unknown to Bob
        client.get().uri("/api/me/tickets").header("Authorization", "Bearer " + bob.token()).exchange().expectBody().jsonPath("$.length()").isEqualTo(0);
        client.get().uri("/api/orders/{o}", order).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void anOrderForAnUnknownHoldOrAMatchNotOnSaleIsRefused() {
        var alice = api.register();
        api.order(alice, MATCH, UUID.randomUUID().toString(), null).expectStatus().isEqualTo(409);
        String hold = api.holdId(alice, 5, 191);
        db.sql("UPDATE match SET status = 'SCHEDULED' WHERE id = 5").fetch().rowsUpdated().block();
        try {
            api.order(alice, 5, hold, null).expectStatus().isEqualTo(409).expectBody().jsonPath("$.error").isEqualTo("MATCH_NOT_ON_SALE");
        } finally {
            db.sql("UPDATE match SET status = 'ON_SALE' WHERE id = 5").fetch().rowsUpdated().block();
        }
    }
}
