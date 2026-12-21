package io.github.makkesamine.blaugrana.booking.auth;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
public class AccountController {

    public record Forgot(String email) {}
    public record Reset(String token, String password) {}
    public record Close(String password) {}

    private final AccountService accounts;
    private final RateLimiter limiter;

    public AccountController(AccountService accounts, RateLimiter limiter) {
        this.accounts = accounts;
        this.limiter = limiter;
    }

    private static String ip(ServerWebExchange ex) {
        var a = ex.getRequest().getRemoteAddress();
        return a == null ? "unknown" : a.getAddress().getHostAddress();
    }

    @PostMapping("/api/auth/forgot")
    Mono<ResponseEntity<Void>> forgot(@RequestBody Forgot body, ServerWebExchange ex) {
        if (body.email() == null || body.email().length() > 254) return Mono.just(ResponseEntity.badRequest().build());
        return limiter.check("forgot-ip", ip(ex), 5, Duration.ofMinutes(1))
                .then(limiter.check("forgot-mail", body.email().trim().toLowerCase(), 3, Duration.ofHours(1)))
                .then(accounts.forgot(body.email()))
                .then(Mono.just(ResponseEntity.accepted().build()));
    }

    @PostMapping("/api/auth/reset")
    Mono<ResponseEntity<Object>> reset(@RequestBody Reset body, ServerWebExchange ex) {
        if (body.token() == null || body.password() == null || body.password().length() < 10 || body.password().length() > 200) {
            return Mono.just(ResponseEntity.badRequest().body(Map.of("error", "INVALID_CREDENTIALS_FORMAT")));
        }
        return limiter.check("reset", ip(ex), 10, Duration.ofMinutes(1))
                .then(accounts.reset(body.token(), body.password()))
                .then(Mono.just(ResponseEntity.noContent().<Object>build()))
                .onErrorResume(AccountService.BadResetToken.class,
                        e -> Mono.just(ResponseEntity.badRequest().body(Map.of("error", "BAD_RESET_TOKEN"))));
    }

    @DeleteMapping("/api/me")
    Mono<ResponseEntity<Object>> close(@AuthenticationPrincipal Jwt jwt, @RequestBody Close body) {
        UUID user = UUID.fromString(jwt.getSubject());
        if (body.password() == null) return Mono.just(ResponseEntity.badRequest().build());
        return limiter.check("close", user.toString(), 5, Duration.ofMinutes(1))
                .then(accounts.delete(user, body.password()))
                .then(Mono.just(ResponseEntity.noContent().header("Set-Cookie",
                        ResponseCookie.from("refresh_token", "").path("/api/auth").maxAge(0).build().toString()).<Object>build()))
                .onErrorResume(AuthService.BadCredentials.class,
                        e -> Mono.just(ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "BAD_PASSWORD"))));
    }
}
