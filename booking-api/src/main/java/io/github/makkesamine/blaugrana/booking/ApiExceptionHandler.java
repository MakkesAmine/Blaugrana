package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import io.github.makkesamine.blaugrana.booking.order.OrderService;
import java.util.Map;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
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

    /**
     * Redis is the gate to every reservation. If it does not answer, nothing is reserved or sold on a guess:
     * the answer is "try again shortly", and service resumes by itself when Redis is back.
     */
    @ExceptionHandler({RedisConnectionFailureException.class, RedisSystemException.class, QueryTimeoutException.class,
            DataAccessResourceFailureException.class, io.lettuce.core.RedisException.class, java.util.concurrent.TimeoutException.class})
    ResponseEntity<Map<String, String>> redisDown(Exception e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "2")
                .body(Map.of("error", "TEMPORARILY_UNAVAILABLE"));
    }
}
