package io.github.makkesamine.blaugrana.booking.gate;

import io.github.makkesamine.blaugrana.common.QrToken;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Entry control. The signature proves the ticket was issued by us; the database decides whether it still
 * opens the gate. "Used" is one conditional update, so two gates reading the same code admit one person.
 */
@RestController
public class GateController {

    public record Scan(String token) {}

    public record Verdict(String result, Long matchId, Integer seatId, String holderName, OffsetDateTime usedAt) {}

    private static final Duration OPENS_BEFORE = Duration.ofHours(3);
    private static final Duration CLOSES_AFTER = Duration.ofHours(3);

    private record Found(UUID id, long matchId, int seatId, String holder, String status, OffsetDateTime usedAt,
            OffsetDateTime kickoff, String nonce) {}

    private final DatabaseClient db;
    private final Clock clock;
    private final PublicKey key;
    private final String encodedKey;

    public GateController(DatabaseClient db, Clock clock, @Value("${blaugrana.qr.public-key:}") String publicKey) {
        this.db = db;
        this.clock = clock;
        this.encodedKey = publicKey.isBlank() ? null : publicKey.trim();
        this.key = encodedKey == null ? null : QrToken.publicKeyFromBase64(encodedKey);
    }

    /** Lets a gate device check signatures while the network is down. */
    @GetMapping("/api/gate/public-key")
    ResponseEntity<Map<String, String>> publicKey() {
        return encodedKey == null ? ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "GATE_NOT_CONFIGURED"))
                : ResponseEntity.ok(Map.of("publicKey", encodedKey));
    }

    @PostMapping("/api/gate/scan")
    Mono<ResponseEntity<Object>> scan(@AuthenticationPrincipal Jwt jwt, @RequestBody Scan body) {
        if (key == null) return Mono.just(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "GATE_NOT_CONFIGURED")));
        UUID steward = UUID.fromString(jwt.getSubject());
        var payload = body.token() == null ? java.util.Optional.<QrToken.Payload>empty() : QrToken.verify(key, body.token().trim());
        Mono<Verdict> verdict = payload.map(this::decide).orElseGet(() -> Mono.just(invalid()));
        return verdict.flatMap(v -> record(steward, payload.map(QrToken.Payload::ticketId).orElse(null), v)
                .thenReturn(ResponseEntity.ok().<Object>body(v)));
    }

    private static Verdict invalid() {
        return new Verdict("INVALID", null, null, null, null);
    }

    private Mono<Verdict> decide(QrToken.Payload p) {
        return find(p).filter(t -> t.nonce().equals(p.nonce()) && t.matchId() == p.matchId() && t.seatId() == p.seatId())
                .flatMap(t -> {
                    if (t.status().equals("CANCELED")) return Mono.just(of("CANCELED", t));
                    if (t.status().equals("USED")) return Mono.just(of("ALREADY_USED", t));
                    var now = clock.instant();
                    if (now.isBefore(t.kickoff().toInstant().minus(OPENS_BEFORE))) return Mono.just(of("NOT_YET", t));
                    if (now.isAfter(t.kickoff().toInstant().plus(CLOSES_AFTER))) return Mono.just(of("CLOSED", t));
                    return db.sql("UPDATE ticket SET status = 'USED', used_at = now() WHERE id = :i AND status = 'VALID'").bind("i", t.id())
                            .fetch().rowsUpdated()
                            .flatMap(n -> n == 1 ? Mono.just(of("ADMITTED", t))
                                    : find(p).map(again -> of(again.status().equals("CANCELED") ? "CANCELED" : "ALREADY_USED", again)));
                })
                .defaultIfEmpty(invalid());
    }

    private static Verdict of(String result, Found t) {
        return new Verdict(result, t.matchId(), t.seatId(), t.holder(), t.usedAt());
    }

    private static UUID ticketId(String text) {
        try {
            return text == null ? null : UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Mono<Found> find(QrToken.Payload p) {
        UUID id = ticketId(p.ticketId());
        if (id == null) return Mono.empty();
        return db.sql("SELECT t.id, t.match_id, t.seat_id, t.holder_name, t.status, t.used_at, m.kickoff, t.qr_nonce"
                        + " FROM ticket t JOIN match m ON m.id = t.match_id WHERE t.id = :i").bind("i", id)
                .map(r -> new Found(r.get("id", UUID.class), r.get("match_id", Long.class), r.get("seat_id", Integer.class),
                        r.get("holder_name", String.class), r.get("status", String.class), r.get("used_at", OffsetDateTime.class),
                        r.get("kickoff", OffsetDateTime.class), r.get("qr_nonce", String.class)))
                .one();
    }

    private Mono<Long> record(UUID steward, String ticketId, Verdict v) {
        // compared as a UUID: casting the column to text would read every ticket at each scan
        var spec = db.sql("INSERT INTO scan_event (ticket_id, steward_id, result) VALUES ((SELECT id FROM ticket WHERE id = :t), :s, :r)")
                .bind("s", steward).bind("r", v.result());
        UUID id = ticketId(ticketId);
        return (id == null ? spec.bindNull("t", UUID.class) : spec.bind("t", id)).fetch().rowsUpdated();
    }
}
