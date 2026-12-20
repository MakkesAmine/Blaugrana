package io.github.makkesamine.blaugrana.ticket;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import io.github.makkesamine.blaugrana.common.QrToken;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class TicketWorkerApplicationTests extends WorkerInfra {

    @Autowired WebTestClient client;
    @Autowired JdbcClient jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TicketDeliveryService delivery;

    @Test
    void healthEndpointIsUp() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void prometheusEndpointExposesMetrics() {
        client.get().uri("/actuator/prometheus").exchange().expectStatus().isOk().expectBody(String.class)
                .value(body -> assertThat(body).contains("jvm_memory_used_bytes"));
    }

    private OrderEvent paidOrder(long eventId, int... seats) {
        UUID user = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        jdbc.sql("INSERT INTO app_user (id, email, password_hash) VALUES (:i, :e, 'x')").param("i", user).param("e", user + "@example.com").update();
        jdbc.sql("INSERT INTO venue (id, name, layout_params) VALUES (1, 'v', '{}') ON CONFLICT DO NOTHING").update();
        jdbc.sql("INSERT INTO zone (id, venue_id, code, tier, side_group, premium) VALUES (1, 1, 'Z', 'LOWER', 'GOAL', false) ON CONFLICT DO NOTHING").update();
        jdbc.sql("INSERT INTO match (id, venue_id, home, away, kickoff, sale_opens_at, demand_class, status) OVERRIDING SYSTEM VALUE"
                + " VALUES (1, 1, 'H', 'A', now() + interval '10 days', now() - interval '1 day', 'STANDARD', 'ON_SALE') ON CONFLICT DO NOTHING").update();
        jdbc.sql("INSERT INTO orders (id, match_id, user_id, status, total_cents, idempotency_key) VALUES (:o, 1, :u, 'PAID', 100, :k)")
                .param("o", order).param("u", user).param("k", "k-" + order).update();
        List<Integer> seatList = new ArrayList<>();
        for (int s : seats) {
            jdbc.sql("INSERT INTO seat (id, venue_id, zone_id, tier, side, sector, row_no, seat_no, accessible, premium, x, y, z, nx, ny)"
                    + " VALUES (:s, 1, 1, 'LOWER', 'TRIBUNA', 1, 1, :s, false, false, 0, 0, 0, 0, 1) ON CONFLICT DO NOTHING").param("s", s).update();
            jdbc.sql("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (1, :s, :o, :n)")
                    .param("s", s).param("o", order).param("n", UUID.randomUUID().toString()).update();
            seatList.add(s);
        }
        return new OrderEvent(eventId, "order.paid", order, 1, user, seatList, 100);
    }

    private long mails(UUID order) {
        return jdbc.sql("SELECT count(*) FROM test_mail WHERE order_id = :o").param("o", order).query(Long.class).single();
    }

    private List<String> tokens(UUID order) {
        return jdbc.sql("SELECT qr_token FROM ticket WHERE order_id = :o AND qr_token IS NOT NULL ORDER BY seat_id").param("o", order).query(String.class).list();
    }

    private void await(java.util.function.BooleanSupplier ok) throws Exception {
        long end = System.currentTimeMillis() + 20_000;
        while (!ok.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(100);
        assertThat(ok.getAsBoolean()).as("condition within 20 s").isTrue();
    }

    @Test
    void aPaidOrderEventGivesSignedQrTokensAndOneTestMail() throws Exception {
        OrderEvent e = paidOrder(9001, 5001, 5002);
        kafka.send("order.paid", e.orderId().toString(), e.toJson());
        await(() -> mails(e.orderId()) == 1);
        List<String> tokens = tokens(e.orderId());
        assertThat(tokens).hasSize(2);
        for (String t : tokens) {
            var payload = QrToken.verify(QR_KEYS.getPublic(), t).orElseThrow();
            assertThat(payload.matchId()).isEqualTo(1);
            assertThat(e.seatIds()).contains(payload.seatId());
        }
    }

    /** Replaying the whole topic must not create a second token or a second e-mail. */
    @Test
    void replayingTheSameEventsChangesNothing() throws Exception {
        OrderEvent e = paidOrder(9002, 5011);
        kafka.send("order.paid", e.orderId().toString(), e.toJson());
        await(() -> mails(e.orderId()) == 1);
        List<String> before = tokens(e.orderId());
        kafka.send("order.paid", e.orderId().toString(), e.toJson()); // delivered again by Kafka
        kafka.send("order.paid", e.orderId().toString(), e.toJson());
        assertThat(delivery.process(e)).isFalse();                    // and handed over directly
        Thread.sleep(2000);
        assertThat(mails(e.orderId())).isEqualTo(1);
        assertThat(tokens(e.orderId())).isEqualTo(before);
    }

    @Test
    void aMessageThatCannotBeReadEndsInTheDeadLetterTopic() throws Exception {
        String garbage = "not json at all " + UUID.randomUUID();
        kafka.send("order.paid", "poison", garbage);
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        boolean found = false;
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of("order.paid.dlt"));
            long end = System.currentTimeMillis() + 25_000;
            while (!found && System.currentTimeMillis() < end) {
                for (var r : c.poll(Duration.ofMillis(500))) found |= garbage.equals(r.value());
            }
        }
        assertThat(found).as("the unreadable message reached order.paid.dlt").isTrue();
    }
}
