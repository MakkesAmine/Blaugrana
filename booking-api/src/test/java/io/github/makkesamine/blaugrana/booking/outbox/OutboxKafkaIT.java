package io.github.makkesamine.blaugrana.booking.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import io.github.makkesamine.blaugrana.booking.TestApi;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.common.OrderEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(OutboxKafkaIT.Config.class)
class OutboxKafkaIT extends FullInfraSupport {

    @TestConfiguration
    static class Config {
        @Bean @Primary PaymentGateway quietGateway() {
            return new PaymentGateway() {
                public Mono<Void> requestPayment(String r, UUID o, int a, String sc) { return Mono.empty(); }
                public Mono<Void> refund(String r) { return Mono.empty(); }
            };
        }
    }

    static final long MATCH = 3;

    @Autowired WebTestClient client;
    @Autowired DatabaseClient db;
    @Autowired OutboxRelay relay;

    private List<OrderEvent> read(String topic, UUID orderId, Duration wait) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<OrderEvent> found = new ArrayList<>();
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of(topic));
            long end = System.currentTimeMillis() + wait.toMillis();
            while (System.currentTimeMillis() < end) {
                c.poll(Duration.ofMillis(300)).forEach(r -> {
                    OrderEvent e = OrderEvent.fromJson(r.value());
                    if (e.orderId().equals(orderId)) found.add(e);
                });
            }
        }
        return found;
    }

    private long unpublished(UUID order) {
        return db.sql("SELECT count(*) FROM outbox WHERE aggregate_id = :a AND published_at IS NULL").bind("a", order.toString())
                .map(r -> r.get(0, Long.class)).one().block();
    }

    @Test
    void theOrderEventIsPublishedOnceWithTheOutboxIdAsEventId() {
        var api = new TestApi(client, WEBHOOK_SECRET);
        var alice = api.register();
        UUID order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 201));
        assertThat(unpublished(order)).isEqualTo(1);
        relay.publishBatch().block();
        assertThat(unpublished(order)).isZero();
        relay.publishBatch().block(); // a second pass finds nothing new
        List<OrderEvent> events = read("order.created", order, Duration.ofSeconds(4));
        assertThat(events).hasSize(1);
        assertThat(events.get(0).seatIds()).containsExactly(201);
        assertThat(events.get(0).eventId()).isPositive();
    }

    /** A backlog larger than a batch: the sends are in flight together, yet one order's events stay in order. */
    @Test
    void aBacklogIsPublishedInBatchesAndInOrder() {
        UUID order = UUID.randomUUID();
        String payload = new OrderEvent(0, "order.created", order, MATCH, UUID.randomUUID(), List.of(1), 100).toJson();
        db.sql("INSERT INTO outbox (aggregate, aggregate_id, type, payload) SELECT 'order', :a, 'order.created', CAST(:p AS jsonb)"
                        + " FROM generate_series(1, 450)")
                .bind("a", order.toString()).bind("p", payload).fetch().rowsUpdated().block();
        int batches = 0;
        while (relay.publishBatch().block() > 0) batches++;
        assertThat(batches).isEqualTo(3);
        assertThat(unpublished(order)).isZero();
        List<Long> ids = read("order.created", order, Duration.ofSeconds(6)).stream().map(OrderEvent::eventId).toList();
        assertThat(ids).hasSize(450).isSorted();
    }

    /** Kafka stops while an order is created: the event waits in the database and is delivered once, afterwards. */
    @Test
    void noEventIsLostWhenKafkaIsDownAndNoneIsDuplicated() {
        var api = new TestApi(client, WEBHOOK_SECRET);
        var alice = api.register();
        var dockerClient = KAFKA.getDockerClient();
        dockerClient.pauseContainerCmd(KAFKA.getContainerId()).exec();
        UUID order;
        try {
            order = api.orderId(alice, MATCH, api.holdId(alice, MATCH, 211)); // the order itself does not need Kafka
            assertThatThrownBy(() -> relay.publishBatch().block()).isNotNull();
            assertThat(unpublished(order)).as("still waiting in the outbox").isEqualTo(1);
        } finally {
            dockerClient.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        for (int i = 0; i < 5 && unpublished(order) > 0; i++) {
            try { relay.publishBatch().block(); } catch (RuntimeException e) { try { Thread.sleep(1000); } catch (InterruptedException x) { throw new IllegalStateException(x); } }
        }
        assertThat(unpublished(order)).isZero();
        // At-least-once: the first attempt may have reached Kafka after the pause, so a message can appear twice.
        // Both copies carry the same event id, which is what lets a consumer ignore the second one.
        List<OrderEvent> events = read("order.created", order, Duration.ofSeconds(4));
        assertThat(events).isNotEmpty();
        assertThat(events.stream().map(OrderEvent::eventId).distinct().count()).as("distinct event ids").isEqualTo(1);
    }
}
