package io.github.makkesamine.blaugrana.booking;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.order.OrderMaintenance;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.time.Duration;
import java.util.UUID;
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

/** Redis stops answering: nothing is reserved on a guess, the shop says "try again", and it recovers on its own. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(RedisOutageIT.Quiet.class)
class RedisOutageIT extends FullInfraSupport {

    @TestConfiguration
    static class Quiet {
        @Bean @Primary PaymentGateway gateway() {
            return new PaymentGateway() {
                public Mono<Void> requestPayment(String r, UUID o, int a, String sc) { return Mono.empty(); }
                public Mono<Void> refund(String r) { return Mono.empty(); }
            };
        }
    }

    @Autowired WebTestClient client;
    @Autowired DatabaseClient db;
    @Autowired ReservationEngine engine;
    @Autowired OrderMaintenance maintenance;

    @Test
    void reservationsAreRefusedCleanlyWhileRedisIsDownAndResumeByThemselves() throws Exception {
        var api = new TestApi(client.mutate().responseTimeout(Duration.ofSeconds(15)).build(), WEBHOOK_SECRET);
        var alice = api.register();
        var bob = api.register();
        String hold = api.holdId(alice, 4, 301);
        UUID order = api.orderId(alice, 4, hold);

        var docker = REDIS.getDockerClient();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            long t0 = System.currentTimeMillis();
            api.hold(bob, 4, 302).expectStatus().isEqualTo(503).expectHeader().valueEquals("Retry-After", "2")
                    .expectBody().jsonPath("$.error").isEqualTo("TEMPORARILY_UNAVAILABLE");
            long refusedAfter = System.currentTimeMillis() - t0;
            System.out.println("REDIS_DOWN_REFUSED_AFTER_MILLIS=" + refusedAfter);
            assertThat(refusedAfter).as("clear answer within a few seconds").isLessThan(6_000);
            // a new order cannot be created either: it needs Redis to know the hold
            api.order(alice, 4, api.hold(alice, 4, 303).expectBody().returnResult().getStatus().value() == 503 ? hold : hold, null)
                    .expectStatus().isEqualTo(503);

            // the payment of the existing order arrives meanwhile: the money side is in the database and still works
            String body = api.webhookBody("evt-" + UUID.randomUUID(), db.sql("SELECT provider_ref FROM payment WHERE order_id = :o").bind("o", order)
                    .map(r -> r.get("provider_ref", String.class)).one().block(), order,
                    db.sql("SELECT total_cents FROM orders WHERE id = :o").bind("o", order).map(r -> r.get("total_cents", Integer.class)).one().block(), "SUCCEEDED");
            api.webhook(body).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("PAID");
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }

        // service resumes without any restart
        int status = 0;
        long end = System.currentTimeMillis() + 20_000;
        while (status != 201 && System.currentTimeMillis() < end) {
            status = api.hold(bob, 4, 302).returnResult(String.class).getStatus().value();
            if (status != 201) Thread.sleep(500);
        }
        assertThat(status).as("a reservation works again after Redis is back").isEqualTo(201);

        // Redis did not hear that seat 301 was sold: the repair reads it from the database
        maintenance.reconcile(4).block();
        assertThat(engine.seatState(4, 301).block()).isEqualTo(2);
        api.hold(api.register(), 4, 301).expectStatus().isEqualTo(409);
    }
}
