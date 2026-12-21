package io.github.makkesamine.blaugrana.booking.pass;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
public class SeasonPassController {

    public record Buy(String zone, String paymentScenario) {}

    private final SeasonPassService passes;
    private final RateLimiter limiter;
    private final boolean demoScenarios;

    public SeasonPassController(SeasonPassService passes, RateLimiter limiter,
            @Value("${blaugrana.payment.demo-scenarios:false}") boolean demoScenarios) {
        this.passes = passes;
        this.limiter = limiter;
        this.demoScenarios = demoScenarios;
    }

    @GetMapping("/api/season-pass/offer")
    Mono<SeasonPassService.Offer> offer() {
        return passes.offer();
    }

    @GetMapping("/api/me/season-passes")
    Flux<SeasonPassService.Pass> mine(@AuthenticationPrincipal Jwt jwt) {
        return passes.mine(UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/api/season-pass")
    Mono<ResponseEntity<SeasonPassService.Pass>> buy(@AuthenticationPrincipal Jwt jwt, @RequestBody Buy body) {
        UUID user = UUID.fromString(jwt.getSubject());
        return limiter.check("pass", user.toString(), 5, Duration.ofMinutes(1))
                .then(passes.buy(user, body.zone(), demoScenarios ? body.paymentScenario() : null))
                .map(p -> ResponseEntity.status(HttpStatus.CREATED).body(p));
    }

    @ExceptionHandler(SeasonPassService.Refused.class)
    ResponseEntity<Map<String, String>> refused(SeasonPassService.Refused e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.reason));
    }
}
