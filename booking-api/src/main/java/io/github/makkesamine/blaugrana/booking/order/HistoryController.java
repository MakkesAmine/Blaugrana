package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.booking.auth.RateLimiter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** A user's past orders (keyset pages, newest first), cancellation and the name written on a ticket. */
@RestController
public class HistoryController {

    public record PastOrder(UUID id, long matchId, String home, String away, OffsetDateTime kickoff, String status, int totalCents,
            List<Integer> seats, OffsetDateTime createdAt, int discountCents, boolean seasonPass) {}

    public record Page(List<PastOrder> items, String next) {}

    public record Holder(String name) {}

    private final DatabaseClient db;
    private final CancellationService cancellation;
    private final RateLimiter limiter;

    public HistoryController(DatabaseClient db, CancellationService cancellation, RateLimiter limiter) {
        this.db = db;
        this.cancellation = cancellation;
        this.limiter = limiter;
    }

    @GetMapping("/api/me/orders")
    Mono<ResponseEntity<Page>> history(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "10") int limit) {
        int size = Math.max(1, Math.min(limit, 50));
        OffsetDateTime before = null;
        UUID beforeId = null;
        if (cursor != null) {
            try {
                String[] c = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
                before = OffsetDateTime.parse(c[0]);
                beforeId = UUID.fromString(c[1]);
            } catch (RuntimeException e) {
                return Mono.just(ResponseEntity.badRequest().build());
            }
        }
        var spec = db.sql("SELECT o.id, o.match_id, m.home, m.away, m.kickoff, o.status, o.total_cents, o.created_at, o.discount_cents, o.season_pass_id IS NOT NULL AS pass,"
                        + " (SELECT array_agg(seat_id ORDER BY seat_id) FROM order_item i WHERE i.order_id = o.id) AS seats"
                        + " FROM orders o JOIN match m ON m.id = o.match_id WHERE o.user_id = :u"
                        + (before == null ? "" : " AND (o.created_at, o.id) < (:at, :id)")
                        + " ORDER BY o.created_at DESC, o.id DESC LIMIT :n")
                .bind("u", UUID.fromString(jwt.getSubject())).bind("n", size + 1);
        if (before != null) spec = spec.bind("at", before).bind("id", beforeId);
        return spec.map(r -> new PastOrder(r.get("id", UUID.class), r.get("match_id", Long.class), r.get("home", String.class),
                        r.get("away", String.class), r.get("kickoff", OffsetDateTime.class), r.get("status", String.class),
                        r.get("total_cents", Integer.class), Arrays.asList(r.get("seats", Integer[].class)),
                        r.get("created_at", OffsetDateTime.class), r.get("discount_cents", Integer.class),
                        Boolean.TRUE.equals(r.get("pass", Boolean.class))))
                .all().collectList().map(all -> {
                    List<PastOrder> items = all.subList(0, Math.min(size, all.size()));
                    String next = null;
                    if (all.size() > size) {
                        PastOrder last = items.get(items.size() - 1);
                        next = Base64.getUrlEncoder().withoutPadding()
                                .encodeToString((last.createdAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
                    }
                    return ResponseEntity.ok(new Page(items, next));
                });
    }

    @PostMapping("/api/orders/{id}/cancel")
    Mono<ResponseEntity<Object>> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        UUID user = UUID.fromString(jwt.getSubject());
        return limiter.check("cancel", user.toString(), 10, Duration.ofMinutes(1))
                .then(cancellation.cancel(user, id, CancellationService.Why.OWNER))
                .map(o -> ResponseEntity.ok().<Object>body(Map.of("id", o, "status", "CANCELED")))
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    /** The name shown to the steward at the gate. Editable until the ticket is used. */
    @PostMapping("/api/me/tickets/{id}/holder")
    Mono<ResponseEntity<Void>> holder(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Holder body) {
        String name = body.name() == null ? "" : body.name().strip();
        if (name.isEmpty() || name.length() > 80) return Mono.just(ResponseEntity.badRequest().build());
        return db.sql("UPDATE ticket t SET holder_name = :n FROM orders o WHERE t.id = :t AND o.id = t.order_id AND o.user_id = :u"
                        + " AND t.status = 'VALID'")
                .bind("n", name).bind("t", id).bind("u", UUID.fromString(jwt.getSubject())).fetch().rowsUpdated()
                .map(n -> n > 0 ? ResponseEntity.noContent().<Void>build() : ResponseEntity.notFound().<Void>build());
    }

    @ExceptionHandler(CancellationService.NotCancellable.class)
    ResponseEntity<Map<String, String>> refused(CancellationService.NotCancellable e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.reason));
    }
}
