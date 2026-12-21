package io.github.makkesamine.blaugrana.booking.queue;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import java.time.Duration;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
public class QueueController {

    private final WaitingRoom room;
    private final RateLimiter limiter;

    public QueueController(WaitingRoom room, RateLimiter limiter) {
        this.room = room;
        this.limiter = limiter;
    }

    /** Join, then call again to follow one's place. */
    @PostMapping("/api/matches/{matchId}/queue")
    Mono<WaitingRoom.Status> join(@PathVariable long matchId, @AuthenticationPrincipal Jwt jwt) {
        UUID user = UUID.fromString(jwt.getSubject());
        return limiter.check("queue", user.toString(), 60, Duration.ofMinutes(1)).then(room.join(matchId, user));
    }
}
