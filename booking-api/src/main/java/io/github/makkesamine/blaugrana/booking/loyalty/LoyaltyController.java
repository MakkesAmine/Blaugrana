package io.github.makkesamine.blaugrana.booking.loyalty;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
public class LoyaltyController {

    private final LoyaltyService loyalty;

    public LoyaltyController(LoyaltyService loyalty) {
        this.loyalty = loyalty;
    }

    @GetMapping("/api/me/loyalty")
    Mono<LoyaltyService.Summary> summary(@AuthenticationPrincipal Jwt jwt) {
        return loyalty.summary(UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/api/me/loyalty/gifts/{code}")
    Mono<Map<String, String>> claim(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        return loyalty.claim(UUID.fromString(jwt.getSubject()), code).map(v -> Map.of("code", code, "voucher", v));
    }

    @ExceptionHandler(LoyaltyService.GiftRefused.class)
    ResponseEntity<Map<String, String>> refused(LoyaltyService.GiftRefused e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.reason));
    }
}
