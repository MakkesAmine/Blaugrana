package io.github.makkesamine.blaugrana.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "blaugrana.rate-limit.register-per-minute=5")
@AutoConfigureWebTestClient
class AuthIT extends FullInfraSupport {

    @Autowired WebTestClient client;
    @Autowired org.springframework.data.redis.core.ReactiveStringRedisTemplate redis;

    @org.junit.jupiter.api.BeforeEach
    void clearRateLimits() {
        redis.keys("rl:*").flatMap(redis::delete).blockLast();
    }

    private static final String PASSWORD = "a-long-test-password";

    private EntityExchangeResult<byte[]> register(String email) {
        return client.post().uri("/api/auth/register").bodyValue(Map.of("email", email, "password", PASSWORD))
                .exchange().expectBody().returnResult();
    }

    private String refreshCookie(EntityExchangeResult<?> r) {
        ResponseCookie c = r.getResponseCookies().getFirst("refresh_token");
        return c == null ? null : c.getValue();
    }

    @Test
    void registerThenLoginGivesAnAccessTokenAndAnHttpOnlyRefreshCookie() {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        var reg = register(email);
        assertThat(reg.getStatus().value()).isEqualTo(201);
        ResponseCookie cookie = reg.getResponseCookies().getFirst("refresh_token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/api/auth");
        client.post().uri("/api/auth/login").bodyValue(Map.of("email", email.toUpperCase(), "password", PASSWORD))
                .exchange().expectStatus().isOk().expectBody().jsonPath("$.accessToken").isNotEmpty();
    }

    @Test
    void aSecondRegistrationWithTheSameEmailAndWrongPasswordsAreRefused() {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        register(email);
        client.post().uri("/api/auth/register").bodyValue(Map.of("email", email, "password", PASSWORD)).exchange().expectStatus().isEqualTo(409);
        client.post().uri("/api/auth/login").bodyValue(Map.of("email", email, "password", "wrong-password-1")).exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/auth/login").bodyValue(Map.of("email", "nobody@example.com", "password", PASSWORD)).exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/auth/register").bodyValue(Map.of("email", "not-an-email", "password", PASSWORD)).exchange().expectStatus().isBadRequest();
        client.post().uri("/api/auth/register").bodyValue(Map.of("email", "short@example.com", "password", "short")).exchange().expectStatus().isBadRequest();
    }

    @Test
    void theRefreshTokenRotatesAndAReplayedOneRevokesTheWholeFamily() {
        String first = refreshCookie(register("u-" + UUID.randomUUID() + "@example.com"));
        var second = client.post().uri("/api/auth/refresh").cookie("refresh_token", first).exchange().expectStatus().isOk().expectBody().returnResult();
        String rotated = refreshCookie(second);
        assertThat(rotated).isNotNull().isNotEqualTo(first);
        // the first token was used up: presenting it again is a theft signal
        client.post().uri("/api/auth/refresh").cookie("refresh_token", first).exchange().expectStatus().isUnauthorized();
        // and now the new token, issued from the same login, is dead too
        client.post().uri("/api/auth/refresh").cookie("refresh_token", rotated).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void logoutKillsTheRefreshToken() {
        String token = refreshCookie(register("u-" + UUID.randomUUID() + "@example.com"));
        client.post().uri("/api/auth/logout").cookie("refresh_token", token).exchange().expectStatus().isNoContent();
        client.post().uri("/api/auth/refresh").cookie("refresh_token", token).exchange().expectStatus().isUnauthorized();
        client.post().uri("/api/auth/refresh").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void tooManyRegistrationsFromOneAddressAnswer429WithRetryAfter() {
        int last = 0;
        String retry = null;
        for (int i = 0; i < 12; i++) {
            var r = register("flood-" + UUID.randomUUID() + "@example.com");
            last = r.getStatus().value();
            if (last == 429) {
                retry = r.getResponseHeaders().getFirst("Retry-After");
                break;
            }
        }
        assertThat(last).isEqualTo(429);
        assertThat(Long.parseLong(retry)).isBetween(1L, 60L);
    }
}
