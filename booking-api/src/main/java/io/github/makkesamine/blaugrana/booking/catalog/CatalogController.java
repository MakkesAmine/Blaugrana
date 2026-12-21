package io.github.makkesamine.blaugrana.booking.catalog;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** The public catalogue: matches and their prices per zone. Prices are estimates, not official figures. */
@RestController
public class CatalogController {

    public record MatchSummary(long id, String home, String away, OffsetDateTime kickoff, String status, String demandClass, String competition, String round, int fromCents) {}

    public record ZonePrice(String zone, String tier, String sideGroup, boolean premium, int amountCents) {}

    public record MatchDetail(long id, String home, String away, OffsetDateTime kickoff, String status, String demandClass, String competition, String round, List<ZonePrice> prices) {}

    private final DatabaseClient db;

    public CatalogController(DatabaseClient db) {
        this.db = db;
    }

    @GetMapping("/api/matches")
    Flux<MatchSummary> matches() {
        return db.sql("SELECT m.id, m.home, m.away, m.kickoff, m.status, m.demand_class, m.competition, m.round, min(p.amount_cents) AS from_cents FROM match m"
                        + " JOIN price p ON p.match_id = m.id WHERE m.status IN ('ON_SALE', 'SOLD_OUT', 'SCHEDULED') GROUP BY m.id ORDER BY m.kickoff")
                .map(r -> new MatchSummary(r.get("id", Long.class), r.get("home", String.class), r.get("away", String.class),
                        r.get("kickoff", OffsetDateTime.class), r.get("status", String.class), r.get("demand_class", String.class),
                        r.get("competition", String.class), r.get("round", String.class), r.get("from_cents", Integer.class)))
                .all();
    }

    @GetMapping("/api/matches/{id}")
    Mono<ResponseEntity<MatchDetail>> match(@PathVariable long id) {
        Mono<List<ZonePrice>> prices = db.sql("SELECT z.code, z.tier, z.side_group, z.premium, p.amount_cents FROM price p JOIN zone z ON z.id = p.zone_id"
                        + " WHERE p.match_id = :m ORDER BY p.amount_cents DESC, z.code").bind("m", id)
                .map(r -> new ZonePrice(r.get("code", String.class), r.get("tier", String.class), r.get("side_group", String.class),
                        Boolean.TRUE.equals(r.get("premium", Boolean.class)), r.get("amount_cents", Integer.class))).all().collectList();
        return db.sql("SELECT id, home, away, kickoff, status, demand_class, competition, round FROM match WHERE id = :m").bind("m", id)
                .map(r -> new Object[] {r.get("id", Long.class), r.get("home", String.class), r.get("away", String.class),
                        r.get("kickoff", OffsetDateTime.class), r.get("status", String.class), r.get("demand_class", String.class),
                        r.get("competition", String.class), r.get("round", String.class)})
                .one().flatMap(m -> prices.map(p -> new MatchDetail((Long) m[0], (String) m[1], (String) m[2], (OffsetDateTime) m[3],
                        (String) m[4], (String) m[5], (String) m[6], (String) m[7], p)))
                .map(ResponseEntity::ok).defaultIfEmpty(ResponseEntity.notFound().build());
    }
}
