package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import io.github.makkesamine.blaugrana.booking.order.OrderService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(RateLimiter.TooManyRequests.class)
    ResponseEntity<Map<String, String>> tooMany(RateLimiter.TooManyRequests e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", Long.toString(e.retryAfterSeconds))
                .body(Map.of("error", "TOO_MANY_REQUESTS"));
    }

    @ExceptionHandler(OrderService.HoldGone.class)
    ResponseEntity<Map<String, String>> holdGone() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "HOLD_GONE"));
    }

    @ExceptionHandler(OrderService.MatchNotOnSale.class)
    ResponseEntity<Map<String, String>> notOnSale() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "MATCH_NOT_ON_SALE"));
    }
}
