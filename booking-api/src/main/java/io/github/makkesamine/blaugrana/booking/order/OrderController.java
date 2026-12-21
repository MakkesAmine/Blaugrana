package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
public class OrderController {

    public record CreateOrder(long matchId, String holdId, String paymentScenario) {}

    private final OrderService orders;
    private final RateLimiter limiter;

    @org.springframework.beans.factory.annotation.Value("${blaugrana.rate-limit.order-per-minute:10}")
    private int ordersPerMinute = 10;

    public OrderController(OrderService orders, RateLimiter limiter) {
        this.orders = orders;
        this.limiter = limiter;
    }

    @PostMapping("/api/orders")
    Mono<ResponseEntity<OrderView>> create(@AuthenticationPrincipal Jwt jwt, @RequestBody CreateOrder body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        UUID user = UUID.fromString(jwt.getSubject());
        return limiter.check("order", user.toString(), ordersPerMinute, Duration.ofMinutes(1))
                .then(orders.create(user, body.matchId(), body.holdId(), key, body.paymentScenario()))
                .map(v -> ResponseEntity.status(v.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(v));
    }

    @GetMapping("/api/orders/{id}")
    Mono<ResponseEntity<OrderView>> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orders.get(UUID.fromString(jwt.getSubject()), id).map(ResponseEntity::ok).defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @GetMapping("/api/me/tickets")
    Flux<OrderService.TicketView> tickets(@AuthenticationPrincipal Jwt jwt) {
        return orders.tickets(UUID.fromString(jwt.getSubject()));
    }
}
