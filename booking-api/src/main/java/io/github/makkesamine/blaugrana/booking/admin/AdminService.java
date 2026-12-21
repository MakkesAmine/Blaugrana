package io.github.makkesamine.blaugrana.booking.admin;

import io.github.makkesamine.blaugrana.booking.order.CancellationService;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Matches, prices, sales figures and which sectors are open. */
@Service
public class AdminService {

    public static class Refused extends RuntimeException {
        public final String reason;
        public Refused(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    public record NewMatch(String home, String away, OffsetDateTime kickoff, OffsetDateTime saleOpensAt, String demandClass) {}

    public record Sales(long id, String home, String away, OffsetDateTime kickoff, String status, String queueMode,
            long ticketsSold, long revenueCents, long closedSectors) {}

    public record Sector(String tier, String side, int sector) {}

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final CancellationService cancellation;

    public AdminService(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, CancellationService cancellation) {
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.cancellation = cancellation;
    }

    public Flux<Sales> matches() {
        return db.sql("SELECT m.id, m.home, m.away, m.kickoff, m.status, m.queue_mode,"
                        + " (SELECT count(*) FROM ticket t WHERE t.match_id = m.id AND t.status <> 'CANCELED') AS sold,"
                        + " (SELECT coalesce(sum(total_cents), 0) FROM orders o WHERE o.match_id = m.id AND o.status = 'PAID') AS revenue,"
                        + " (SELECT count(*) FROM closure c WHERE c.match_id = m.id) AS closed FROM match m ORDER BY m.kickoff")
                .map(r -> new Sales(r.get("id", Long.class), r.get("home", String.class), r.get("away", String.class),
                        r.get("kickoff", OffsetDateTime.class), r.get("status", String.class), r.get("queue_mode", String.class),
                        r.get("sold", Long.class), r.get("revenue", Long.class), r.get("closed", Long.class)))
                .all();
    }

    /** A new match takes the prices of an existing match of the same demand class. */
    public Mono<Long> create(NewMatch n) {
        if (n.home() == null || n.home().isBlank() || n.away() == null || n.away().isBlank() || n.kickoff() == null
                || n.saleOpensAt() == null || !n.saleOpensAt().isBefore(n.kickoff())
                || !Set.of("STANDARD", "BIG", "CLASICO").contains(n.demandClass() == null ? "" : n.demandClass())) {
            return Mono.error(new Refused("INVALID_MATCH"));
        }
        Mono<Long> work = db.sql("INSERT INTO match (venue_id, home, away, kickoff, sale_opens_at, demand_class, status)"
                        + " SELECT min(id), :h, :a, :k, :s, :d, 'ON_SALE' FROM venue RETURNING id")
                .bind("h", n.home().strip()).bind("a", n.away().strip()).bind("k", n.kickoff()).bind("s", n.saleOpensAt())
                .bind("d", n.demandClass()).map(r -> r.get("id", Long.class)).one()
                .flatMap(id -> db.sql("INSERT INTO price (match_id, zone_id, amount_cents) SELECT :n, zone_id, amount_cents FROM price"
                                + " WHERE match_id = (SELECT min(id) FROM match WHERE demand_class = :d AND id <> :n)")
                        .bind("n", id).bind("d", n.demandClass()).fetch().rowsUpdated()
                        .flatMap(rows -> rows == 0 ? Mono.error(new Refused("NO_REFERENCE_PRICES")) : Mono.just(id)));
        return tx.transactional(work);
    }

    public Mono<Boolean> setPrice(long match, String zone, int cents) {
        if (cents <= 0) return Mono.error(new Refused("INVALID_PRICE"));
        return db.sql("UPDATE price p SET amount_cents = :c FROM zone z WHERE p.zone_id = z.id AND p.match_id = :m AND z.code = :z")
                .bind("c", cents).bind("m", match).bind("z", zone).fetch().rowsUpdated().map(n -> n > 0);
    }

    /** Cancelling a match refunds every order. */
    public Mono<Boolean> setStatus(long match, String status) {
        if (!Set.of("SCHEDULED", "ON_SALE", "SOLD_OUT", "FINISHED", "CANCELED").contains(status == null ? "" : status)) {
            return Mono.error(new Refused("INVALID_STATUS"));
        }
        Mono<Void> refunds = !status.equals("CANCELED") ? Mono.empty()
                : db.sql("SELECT id, user_id FROM orders WHERE match_id = :m AND status IN ('CREATED', 'PAID')").bind("m", match)
                        .map(r -> new UUID[] {r.get("id", UUID.class), r.get("user_id", UUID.class)}).all().collectList()
                        .flatMapMany(Flux::fromIterable)
                        .concatMap(o -> cancellation.cancel(o[1], o[0], CancellationService.Why.MATCH_CANCELED)
                                .onErrorResume(CancellationService.NotCancellable.class, e -> Mono.empty()))
                        .then();
        return db.sql("UPDATE match SET status = :s WHERE id = :m").bind("s", status).bind("m", match).fetch().rowsUpdated()
                .flatMap(n -> refunds.thenReturn(n > 0));
    }

    public Flux<Sector> sectors() {
        return db.sql("SELECT DISTINCT tier, side, sector FROM seat ORDER BY tier, side, sector")
                .map(r -> new Sector(r.get("tier", String.class), r.get("side", String.class), r.get("sector", Short.class).intValue())).all();
    }

    public Flux<Sector> closures(long match) {
        return db.sql("SELECT tier, side, sector FROM closure WHERE match_id = :m ORDER BY tier, side, sector").bind("m", match)
                .map(r -> new Sector(r.get("tier", String.class), r.get("side", String.class), r.get("sector", Short.class).intValue())).all();
    }

    /** The phases of camp-nou.json as presets: the two lower tiers, or everything. */
    public Mono<List<Sector>> preset(String name) {
        if ("FULL".equals(name)) return Mono.just(List.of());
        if (!"TIERS_1_2".equals(name)) return Mono.error(new Refused("UNKNOWN_PRESET"));
        return sectors().filter(s -> s.tier().equals("PREMIUM") || s.tier().equals("UPPER")).collectList();
    }

    /** Makes exactly these sectors closed. Refused as a whole if a seat to close is held or sold. */
    public Mono<Void> setClosures(long match, List<Sector> wanted) {
        return Mono.zip(closures(match).collectList(), sectors().collectList()).flatMap(t -> {
            var now = new java.util.HashSet<>(t.getT1());
            var target = wanted.stream().collect(Collectors.toSet());
            if (!t.getT2().containsAll(target)) return Mono.error(new Refused("UNKNOWN_SECTOR"));
            List<Sector> close = target.stream().filter(s -> !now.contains(s)).toList();
            List<Sector> open = now.stream().filter(s -> !target.contains(s)).toList();
            return seatsOf(close).flatMap(toClose -> sold(match, toClose)
                    .flatMap(used -> used ? Mono.<Boolean>error(new Refused("SEATS_IN_USE"))
                            : toClose.isEmpty() ? Mono.just(true) : engine.block(match, toClose, false))
                    .flatMap(ok -> ok ? save(match, close, open) : Mono.error(new Refused("SEATS_IN_USE")))
                    .then(seatsOf(open).flatMap(toOpen -> toOpen.isEmpty() ? Mono.empty() : engine.unblock(match, toOpen).then())));
        });
    }

    private Mono<Boolean> sold(long match, List<Integer> seats) {
        if (seats.isEmpty()) return Mono.just(false);
        return db.sql("SELECT EXISTS (SELECT 1 FROM order_item i JOIN orders o ON o.id = i.order_id"
                        + " WHERE o.match_id = :m AND o.status IN ('CREATED', 'PAID') AND i.seat_id = ANY(:s)) AS used")
                .bind("m", match).bind("s", seats.toArray(Integer[]::new)).map(r -> r.get("used", Boolean.class)).one();
    }

    private Mono<List<Integer>> seatsOf(List<Sector> sectors) {
        return Flux.fromIterable(sectors).concatMap(s -> db.sql("SELECT id FROM seat WHERE tier = :t AND side = :s AND sector = :n")
                        .bind("t", s.tier()).bind("s", s.side()).bind("n", (short) s.sector())
                        .map(r -> r.get("id", Integer.class)).all())
                .collectList().map(ArrayList::new);
    }

    private Mono<Void> save(long match, List<Sector> close, List<Sector> open) {
        Mono<Void> added = Flux.fromIterable(close).concatMap(s -> db
                        .sql("INSERT INTO closure (match_id, tier, side, sector) VALUES (:m, :t, :s, :n) ON CONFLICT DO NOTHING")
                        .bind("m", match).bind("t", s.tier()).bind("s", s.side()).bind("n", (short) s.sector()).fetch().rowsUpdated())
                .then();
        Mono<Void> removed = Flux.fromIterable(open).concatMap(s -> db
                        .sql("DELETE FROM closure WHERE match_id = :m AND tier = :t AND side = :s AND sector = :n")
                        .bind("m", match).bind("t", s.tier()).bind("s", s.side()).bind("n", (short) s.sector()).fetch().rowsUpdated())
                .then();
        return tx.transactional(added.then(removed));
    }
}
