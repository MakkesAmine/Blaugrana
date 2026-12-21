package io.github.makkesamine.blaugrana.booking;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.pass.SeasonPassService;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.util.ArrayList;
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
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Loyalty tiers, discounts and gifts; season passes. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "PT60S")
@Import(SeasonAndLoyaltyIT.Config.class)
class SeasonAndLoyaltyIT extends FullInfraSupport {

    static final class FakeGateway implements PaymentGateway {
        final List<String> requested = new CopyOnWriteArrayList<>();
        final List<String> refunds = new CopyOnWriteArrayList<>();
        @Override public Mono<Void> requestPayment(String ref, UUID id, int amount, String scenario) { requested.add(ref); return Mono.empty(); }
        @Override public Mono<Void> refund(String ref) { refunds.add(ref); return Mono.empty(); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary FakeGateway loyaltyGateway() { return new FakeGateway(); }
    }

    @Autowired WebTestClient client;
    @Autowired DatabaseClient db;
    @Autowired ReservationEngine engine;
    @Autowired FakeGateway gateway;
    @Autowired SeasonPassService passes;

    TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(client, WEBHOOK_SECRET);
        // only the matches a test creates count as "remaining league matches"
        db.sql("UPDATE match SET competition = 'Friendly' WHERE competition = 'La Liga'").fetch().rowsUpdated().block();
    }

    private <T> T one(Class<T> type, String sql, Object bind) {
        return db.sql(sql).bind(0, bind).map(r -> r.get(0, type)).one().block();
    }

    private long newMatch(int hoursFromNow) {
        Long id = db.sql("INSERT INTO match (venue_id, home, away, kickoff, sale_opens_at, demand_class, status, competition)"
                        + " VALUES (1, 'Blaugrana', 'Test opponent', now() + make_interval(hours => :h), now() - interval '1 day',"
                        + " 'STANDARD', 'ON_SALE', 'La Liga') RETURNING id")
                .bind("h", hoursFromNow).map(r -> r.get("id", Long.class)).one().block();
        db.sql("INSERT INTO price (match_id, zone_id, amount_cents) SELECT :n, zone_id, amount_cents FROM price WHERE match_id = 2")
                .bind("n", id).fetch().rowsUpdated().block();
        return id;
    }

    private UUID paidOrder(TestApi.User user, long match, int... seats) {
        UUID order = api.orderId(user, match, api.holdId(user, match, seats));
        int total = one(Integer.class, "SELECT total_cents FROM orders WHERE id = $1", order);
        String ref = one(String.class, "SELECT provider_ref FROM payment WHERE order_id = $1", order);
        api.webhook(api.webhookBody("evt-" + UUID.randomUUID(), ref, order, total, "SUCCEEDED")).expectStatus().isOk();
        return order;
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

    private Map<String, Object> loyalty(TestApi.User user) {
        return json(call(HttpMethod.GET, user, null, "/api/me/loyalty"));
    }

    private int orderColumn(UUID order, String column) {
        return one(Integer.class, "SELECT " + column + " FROM orders WHERE id = $1", order);
    }

    @Test
    void onlyMatchesThatCanNoLongerBeCancelledEarnADiscount() {
        TestApi.User user = api.register();
        for (int i = 0; i < 3; i++) paidOrder(user, newMatch(100 + i), 10); // could still be cancelled
        assertThat(loyalty(user).get("discountPercent")).isEqualTo(0);
        assertThat(orderColumn(paidOrder(user, newMatch(110), 10), "discount_cents")).isZero();

        UUID fullPrice = paidOrder(user, newMatch(2), 10); // inside the 24 h cut-off
        paidOrder(user, newMatch(3), 10);
        paidOrder(user, newMatch(4), 10);
        assertThat(loyalty(user)).containsEntry("tier", "BLAUGRANA").containsEntry("discountPercent", 5);

        UUID discounted = paidOrder(user, newMatch(111), 10);
        assertThat(orderColumn(discounted, "discount_cents")).isPositive();
        assertThat(orderColumn(discounted, "total_cents") + orderColumn(discounted, "discount_cents"))
                .isEqualTo(orderColumn(fullPrice, "total_cents"));
        call(HttpMethod.POST, user, null, "/api/orders/{id}/cancel", fullPrice).expectStatus().isEqualTo(409);
    }

    @Test
    void aGiftNeedsMatchesThatCanNoLongerBeCancelledAndIsClaimedOnce() {
        TestApi.User user = api.register();
        for (int i = 0; i < 3; i++) paidOrder(user, newMatch(200 + i), 20);
        call(HttpMethod.POST, user, null, "/api/me/loyalty/gifts/SCARF").expectStatus().isEqualTo(409);

        for (int i = 0; i < 3; i++) paidOrder(user, newMatch(2 + i), 20); // inside the 24 h cut-off
        Object first = json(call(HttpMethod.POST, user, null, "/api/me/loyalty/gifts/SCARF")).get("voucher");
        Object again = json(call(HttpMethod.POST, user, null, "/api/me/loyalty/gifts/SCARF")).get("voucher");
        assertThat(again).isEqualTo(first);
        assertThat(one(Long.class, "SELECT count(*) FROM reward_claim WHERE user_id = $1", user.id())).isEqualTo(1);
        call(HttpMethod.POST, user, null, "/api/me/loyalty/gifts/TOUR").expectStatus().isEqualTo(409);
    }

    private record Bought(UUID pass, String ref, int seat, int price, List<Long> matches) {}

    private Bought buyPass(TestApi.User user) {
        List<Long> matches = new ArrayList<>(List.of(newMatch(300), newMatch(301), newMatch(302)));
        Map<String, Object> pass = json(call(HttpMethod.POST, user, Map.of("zone", "LOWER_GOAL"), "/api/season-pass"));
        UUID id = UUID.fromString((String) pass.get("id"));
        return new Bought(id, one(String.class, "SELECT provider_ref FROM season_pass WHERE id = $1", id),
                (Integer) pass.get("seatId"), (Integer) pass.get("priceCents"), matches);
    }

    private void answer(Bought pass, String event, String status) {
        api.webhook(api.webhookBody(event, pass.ref(), pass.pass(), pass.price(), status)).expectStatus().isOk();
    }

    private long passTickets(UUID pass) {
        return one(Long.class, "SELECT count(*) FROM ticket t JOIN orders o ON o.id = t.order_id WHERE o.season_pass_id = $1", pass);
    }

    private String passStatus(UUID pass) {
        return one(String.class, "SELECT status FROM season_pass WHERE id = $1", pass);
    }

    @Test
    void aPassGivesTheSameSeatForEveryRemainingMatchExactlyOnce() {
        TestApi.User user = api.register();
        Bought pass = buyPass(user);
        for (long m : pass.matches()) assertThat(engine.seatState(m, pass.seat()).block()).as("held").isEqualTo(1);

        String event = "evt-" + UUID.randomUUID();
        answer(pass, event, "SUCCEEDED");
        answer(pass, event, "SUCCEEDED"); // replayed
        answer(pass, "evt-" + UUID.randomUUID(), "SUCCEEDED"); // a second event for the same pass

        assertThat(passStatus(pass.pass())).isEqualTo("ACTIVE");
        assertThat(passTickets(pass.pass())).isEqualTo(3);
        assertThat(one(Long.class, "SELECT sum(total_cents) FROM orders WHERE season_pass_id = $1", pass.pass()))
                .isEqualTo((long) pass.price());
        for (long m : pass.matches()) assertThat(engine.seatState(m, pass.seat()).block()).as("sold").isEqualTo(2);

        call(HttpMethod.POST, user, Map.of("zone", "LOWER_GOAL"), "/api/season-pass").expectStatus().isEqualTo(409);
        UUID order = db.sql("SELECT id FROM orders WHERE season_pass_id = :p LIMIT 1").bind("p", pass.pass())
                .map(r -> r.get("id", UUID.class)).one().block();
        call(HttpMethod.POST, user, null, "/api/orders/{id}/cancel", order).expectStatus().isEqualTo(409);
    }

    @Test
    void manyBuyersAtTheSameMomentEachGetASeatOfTheirOwn() {
        for (int i = 0; i < 3; i++) newMatch(400 + i);
        List<UUID> buyers = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            UUID id = UUID.randomUUID();
            db.sql("INSERT INTO app_user (id, email, password_hash) VALUES (:i, :e, 'unused')")
                    .bind("i", id).bind("e", id + "@example.com").fetch().rowsUpdated().block();
            buyers.add(id);
        }
        List<Integer> seats = Flux.fromIterable(buyers)
                .flatMap(buyer -> passes.buy(buyer, "LOWER_GOAL", null).map(SeasonPassService.Pass::seatId)
                        .onErrorResume(SeasonPassService.Refused.class, e -> Mono.empty()), buyers.size())
                .collectList().block();
        assertThat(seats).hasSize(buyers.size()).doesNotHaveDuplicates();
    }

    @Test
    void aRefusedPaymentFreesTheSeatEverywhere() {
        Bought pass = buyPass(api.register());
        answer(pass, "evt-" + UUID.randomUUID(), "FAILED");
        assertThat(passStatus(pass.pass())).isEqualTo("FAILED");
        assertThat(passTickets(pass.pass())).isZero();
        for (long m : pass.matches()) assertThat(engine.seatState(m, pass.seat()).block()).isZero();
    }

    @Test
    void aSeatSoldMeanwhileRefundsTheWholePass() {
        TestApi.User other = api.register();
        Bought pass = buyPass(api.register());
        long last = pass.matches().get(2);
        // as if Redis had been emptied: the database already has a ticket for one of the matches
        UUID order = UUID.randomUUID();
        db.sql("INSERT INTO orders (id, match_id, user_id, status, total_cents, idempotency_key) VALUES (:i, :m, :u, 'PAID', 100, :k)")
                .bind("i", order).bind("m", last).bind("u", other.id()).bind("k", "x-" + order).fetch().rowsUpdated().block();
        db.sql("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (:m, :s, :o, :n)")
                .bind("m", last).bind("s", pass.seat()).bind("o", order).bind("n", order.toString()).fetch().rowsUpdated().block();

        answer(pass, "evt-" + UUID.randomUUID(), "SUCCEEDED");

        assertThat(passStatus(pass.pass())).isEqualTo("REFUNDED");
        assertThat(passTickets(pass.pass())).isZero();
        assertThat(gateway.refunds).contains(pass.ref());
    }
}
