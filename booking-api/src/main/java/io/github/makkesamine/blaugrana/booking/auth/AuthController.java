package io.github.makkesamine.blaugrana.booking.auth;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record Credentials(String email, String password) {}
    public record SessionResponse(String accessToken, long expiresInSeconds, UUID userId, String email, String role) {}

    private static final String COOKIE = "refresh_token";

    private final AuthService auth;
    private final RateLimiter limiter;
    private final AuthProperties props;
    private final int registerLimit;
    private final int loginLimit;

    public AuthController(AuthService auth, RateLimiter limiter, AuthProperties props,
            @Value("${blaugrana.rate-limit.register-per-minute:5}") int registerLimit,
            @Value("${blaugrana.rate-limit.login-per-minute:10}") int loginLimit) {
        this.registerLimit = registerLimit;
        this.loginLimit = loginLimit;
        this.auth = auth;
        this.limiter = limiter;
        this.props = props;
    }

    private static String ip(ServerWebExchange ex) {
        var addr = ex.getRequest().getRemoteAddress();
        return addr == null ? "unknown" : addr.getAddress().getHostAddress();
    }

    @PostMapping("/register")
    Mono<ResponseEntity<Object>> register(@RequestBody Credentials c, ServerWebExchange ex) {
        if (c.email() == null || !c.email().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || c.email().length() > 254
                || c.password() == null || c.password().length() < 10 || c.password().length() > 200) {
            return Mono.just(ResponseEntity.badRequest().body(Map.of("error", "INVALID_CREDENTIALS_FORMAT")));
        }
        return limiter.check("register", ip(ex), registerLimit, Duration.ofMinutes(1))
                .then(auth.register(c.email(), c.password()))
                .map(s -> session(s, HttpStatus.CREATED))
                .onErrorResume(AuthService.EmailTaken.class, e -> Mono.just(ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "EMAIL_TAKEN"))));
    }

    @PostMapping("/login")
    Mono<ResponseEntity<Object>> login(@RequestBody Credentials c, ServerWebExchange ex) {
        if (c.email() == null || c.password() == null) return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
        return limiter.check("login", ip(ex), loginLimit, Duration.ofMinutes(1))
                .then(auth.login(c.email(), c.password()))
                .map(s -> session(s, HttpStatus.OK))
                .onErrorResume(AuthService.BadCredentials.class, e -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "BAD_CREDENTIALS"))));
    }

    @PostMapping("/refresh")
    Mono<ResponseEntity<Object>> refresh(@CookieValue(name = COOKIE, required = false) String token, ServerWebExchange ex) {
        return limiter.check("refresh", ip(ex), 30, Duration.ofMinutes(1))
                .then(auth.refresh(token))
                .map(s -> session(s, HttpStatus.OK))
                .onErrorResume(AuthService.BadRefresh.class, e -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).header("Set-Cookie", cookie("", Duration.ZERO).toString()).build()));
    }

    @PostMapping("/logout")
    Mono<ResponseEntity<Void>> logout(@CookieValue(name = COOKIE, required = false) String token) {
        return auth.logout(token).then(Mono.just(ResponseEntity.noContent().header("Set-Cookie", cookie("", Duration.ZERO).toString()).<Void>build()));
    }

    private ResponseEntity<Object> session(AuthService.Session s, HttpStatus status) {
        return ResponseEntity.status(status).header("Set-Cookie", cookie(s.refreshToken(), props.refreshTtl()).toString())
                .body(new SessionResponse(s.accessToken(), s.expiresInSeconds(), s.userId(), s.email(), s.role()));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.secureCookie()).sameSite("Strict")
                .path("/api/auth").maxAge(maxAge).build();
    }
}
