package io.github.makkesamine.blaugrana.booking.catalog;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class CatalogIT extends FullInfraSupport {

    @Autowired WebTestClient client;

    @Test
    void theMatchListIsPublicAndOrderedByDate() {
        client.get().uri("/api/matches").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(20).jsonPath("$[0].id").isEqualTo(1).jsonPath("$[0].fromCents").isEqualTo(20400)
                .jsonPath("$[5].demandClass").isEqualTo("CLASICO").jsonPath("$[5].fromCents").isEqualTo(48200);
    }

    @Test
    void aMatchShowsOneEstimatedPricePerZone() {
        client.get().uri("/api/matches/1").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.prices.length()").isEqualTo(12).jsonPath("$.away").isEqualTo("Ebro CF");
        client.get().uri("/api/matches/999").exchange().expectStatus().isNotFound();
    }
}
