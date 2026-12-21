package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.RequestHeader;
import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import io.github.makkesamine.blaugrana.booking.queue.WaitingRoom;
import java.time.Duration;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Temporary seat holds. The caller is the user of the access token. A hold that is not yours is answered
 * like an unknown one.
 */
@RestController
@RequestMapping("/api/matches/{matchId}/holds")
public class HoldController {

    public record HoldRequest(List<Integer> seatIds) {}

    public record HoldResponse(String holdId, Instant expiresAt, boolean replayed) {}

    public record ConflictResponse(String error, List<Integer> seats) {}

    public record ExtendResponse(Instant expiresAt) {}

    private final ReservationEngine engine;
    private final RateLimiter limiter;
    private final WaitingRoom room;

    @org.springframework.beans.factory.annotation.Value("${blaugrana.rate-limit.hold-per-minute:30}")
    private int holdsPerMinute = 30;

    public HoldController(ReservationEngine engine, RateLimiter limiter, WaitingRoom room) {
        this.room = room;
        this.engine = engine;
        this.limiter = limiter;
    }

    @PostMapping
    Mono<ResponseEntity<Object>> create(
            @PathVariable long matchId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody HoldRequest body) {
        UUID user = UUID.fromString(jwt.getSubject());
        if (body.seatIds() == null) {
            return Mono.just(ResponseEntity.badRequest().body(new ConflictResponse("INVALID_REQUEST", List.of())));
        }
        return limiter.check("hold", user.toString(), holdsPerMinute, Duration.ofMinutes(1))
                .then(room.mayReserve(matchId, user))
                .flatMap(may -> may ? engine.reserve(matchId, user, body.seatIds(), idempotencyKey).map(this::answer)
                        : Mono.just(ResponseEntity.status(HttpStatus.FORBIDDEN).<Object>body(new ConflictResponse("QUEUE_REQUIRED", List.of()))));
    }

    private ResponseEntity<Object> answer(ReserveOutcome outcome) {
        return switch (outcome) {
            case ReserveOutcome.Held h -> ResponseEntity.status(h.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                    .<Object>body(new HoldResponse(h.holdId(), h.expiresAt(), h.replayed()));
            case ReserveOutcome.Conflict c -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Object>body(new ConflictResponse("SEATS_UNAVAILABLE", c.refusedSeats()));
            case ReserveOutcome.Invalid i -> ResponseEntity.badRequest()
                    .<Object>body(new ConflictResponse("INVALID_REQUEST", List.of()));
        };
    }

    @DeleteMapping("/{holdId}")
    Mono<ResponseEntity<Void>> release(@PathVariable long matchId, @PathVariable String holdId, @AuthenticationPrincipal Jwt jwt) {
        return engine.release(matchId, UUID.fromString(jwt.getSubject()), holdId)
                .map(freed -> freed > 0 ? ResponseEntity.noContent().<Void>build() : ResponseEntity.notFound().<Void>build());
    }

    @PostMapping("/{holdId}/extend")
    Mono<ResponseEntity<Object>> extend(@PathVariable long matchId, @PathVariable String holdId, @AuthenticationPrincipal Jwt jwt) {
        return engine.extend(matchId, UUID.fromString(jwt.getSubject()), holdId).map(outcome -> switch (outcome) {
            case ExtendOutcome.Extended e -> ResponseEntity.ok().<Object>body(new ExtendResponse(e.expiresAt()));
            case ExtendOutcome.AlreadyExtended a -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Object>body(new ConflictResponse("ALREADY_EXTENDED", List.of()));
            case ExtendOutcome.NotFound n -> ResponseEntity.status(HttpStatus.NOT_FOUND).<Object>build();
        });
    }
}
