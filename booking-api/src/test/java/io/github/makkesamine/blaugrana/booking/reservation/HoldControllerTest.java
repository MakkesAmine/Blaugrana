package io.github.makkesamine.blaugrana.booking.reservation;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import io.github.makkesamine.blaugrana.booking.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class HoldControllerTest extends FullInfraSupport {

    @Autowired WebTestClient client;

    private TestApi api() {
        return new TestApi(client, WEBHOOK_SECRET);
    }

    @Test
    void createAHoldAndReplayItWithTheSameIdempotencyKey() {
        var alice = api().register();
        client.post().uri("/api/matches/7001/holds").header("Authorization", "Bearer " + alice.token()).header("Idempotency-Key", "k1")
                .bodyValue(Map.of("seatIds", List.of(5, 6))).exchange().expectStatus().isCreated();
        client.post().uri("/api/matches/7001/holds").header("Authorization", "Bearer " + alice.token()).header("Idempotency-Key", "k1")
                .bodyValue(Map.of("seatIds", List.of(5, 6))).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.replayed").isEqualTo(true);
    }

    @Test
    void aTakenSeatAnswers409WithTheRefusedSeats() {
        api().hold(api().register(), 7002, 9).expectStatus().isCreated();
        api().hold(api().register(), 7002, 8, 9).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.error").isEqualTo("SEATS_UNAVAILABLE").jsonPath("$.seats[0]").isEqualTo(9);
    }

    @Test
    void badRequestsAnswer400() {
        var u = api().register();
        api().hold(u, 7003, 1, 2, 3, 4, 5, 6, 7).expectStatus().isBadRequest();
        api().hold(u, 7003, 999_999).expectStatus().isBadRequest();
    }

    @Test
    void withoutALoginTheAnswerIs401() {
        client.post().uri("/api/matches/7003/holds").bodyValue(Map.of("seatIds", List.of(1))).exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/matches/7003/holds").header("Authorization", "Bearer garbage").bodyValue(Map.of("seatIds", List.of(1)))
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void onlyTheOwnerCanReleaseOrExtendAndAForeignHoldLooksUnknown() {
        var alice = api().register();
        var bob = api().register();
        String holdId = api().holdId(alice, 7004, 20);
        client.delete().uri("/api/matches/7004/holds/{h}", holdId).header("Authorization", "Bearer " + bob.token()).exchange().expectStatus().isNotFound();
        client.post().uri("/api/matches/7004/holds/{h}/extend", holdId).header("Authorization", "Bearer " + bob.token()).exchange().expectStatus().isNotFound();
        client.post().uri("/api/matches/7004/holds/{h}/extend", holdId).header("Authorization", "Bearer " + alice.token()).exchange().expectStatus().isOk();
        client.post().uri("/api/matches/7004/holds/{h}/extend", holdId).header("Authorization", "Bearer " + alice.token()).exchange().expectStatus().isEqualTo(409);
        client.delete().uri("/api/matches/7004/holds/{h}", holdId).header("Authorization", "Bearer " + alice.token()).exchange().expectStatus().isNoContent();
        api().hold(bob, 7004, 20).expectStatus().isCreated();
    }
}
