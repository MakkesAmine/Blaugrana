package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.booking.pass.SeasonPassService;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Periodic repairs: orders whose payment never came, and Redis that does not know a seat is sold. */
public class OrderMaintenance {

    private static final Logger log = LoggerFactory.getLogger(OrderMaintenance.class);

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final OrderEvents events;
    private final Duration paymentTimeout;
    private Disposable subscription;
    private final SeasonPassService passes;

    public OrderMaintenance(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, OrderEvents events, Duration paymentTimeout, SeasonPassService passes) {
        this.passes = passes;
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.events = events;
        this.paymentTimeout = paymentTimeout;
    }

    public void start() {
        subscription = Flux.interval(Duration.ofSeconds(30), Schedulers.parallel()).onBackpressureDrop()
                .concatMap(t -> expireStaleOrders().then(passes.expire(paymentTimeout)).then(reconcileAllMatches()).onErrorResume(e -> {
                    log.warn("maintenance failed: {}", e.toString());
                    return Mono.empty();
                })).subscribe();
        reconcileAllMatches().onErrorResume(e -> Mono.empty()).subscribe(); // at start-up: Redis may have been emptied
    }

    public void stop() {
        if (subscription != null) subscription.dispose();
    }

    private record Stale(UUID id, long matchId, UUID user, String holdId, int total, List<Integer> seats) {}

    /** CREATED orders older than the payment timeout become EXPIRED and give their seats back. */
    public Mono<Long> expireStaleOrders() {
        return db.sql("SELECT id FROM orders WHERE status = 'CREATED' AND created_at < now() - make_interval(secs => :s) ORDER BY created_at LIMIT 100")
                .bind("s", (double) paymentTimeout.toMillis() / 1000.0).map(r -> r.get("id", UUID.class)).all()
                .concatMap(id -> tx.transactional(expire(id))).filter(b -> b).count();
    }

    private Mono<Boolean> expire(UUID id) {
        return db.sql("UPDATE orders SET status = 'EXPIRED', updated_at = now() WHERE id = :i AND status = 'CREATED'"
                        + " RETURNING match_id, user_id, hold_id, total_cents").bind("i", id)
                .map(r -> new Object[] {r.get("match_id", Long.class), r.get("user_id", UUID.class), r.get("hold_id", String.class), r.get("total_cents", Integer.class)})
                .one()
                .flatMap(o -> db.sql("SELECT seat_id FROM order_item WHERE order_id = :i").bind("i", id).map(r -> r.get("seat_id", Integer.class)).all().collectList()
                        .flatMap(seats -> db.sql("UPDATE payment SET status = 'FAILED' WHERE order_id = :i AND status = 'PENDING'").bind("i", id).fetch().rowsUpdated()
                                .then(events.record("order.expired", id, (Long) o[0], (UUID) o[1], seats, (Integer) o[3]))
                                .then(engine.release((Long) o[0], (UUID) o[1], (String) o[2]))
                                .thenReturn(true)))
                .defaultIfEmpty(false);
    }

    /** The database says which seats are sold; Redis is told. */
    public Mono<Void> reconcileAllMatches() {
        return db.sql("SELECT m.id AS match_id FROM match m WHERE m.status = 'ON_SALE' AND (EXISTS (SELECT 1 FROM ticket t WHERE t.match_id = m.id)"
                + " OR EXISTS (SELECT 1 FROM closure c WHERE c.match_id = m.id))")
                .map(r -> r.get("match_id", Long.class)).all()
                .concatMap(this::reconcile).then();
    }

    private Mono<Void> freeCancelled(long matchId) {
        return db.sql("SELECT DISTINCT t.seat_id FROM ticket t WHERE t.match_id = :m AND t.status = 'CANCELED' AND NOT EXISTS"
                        + " (SELECT 1 FROM ticket a WHERE a.match_id = t.match_id AND a.seat_id = t.seat_id AND a.status <> 'CANCELED')")
                .bind("m", matchId).map(r -> r.get("seat_id", Integer.class)).all().buffer(1000)
                .concatMap(chunk -> engine.unsell(matchId, chunk)).then();
    }

    private Mono<Void> closeAgain(long matchId) {
        return db.sql("SELECT s.id FROM closure c JOIN seat s ON s.tier = c.tier AND s.side = c.side AND s.sector = c.sector"
                        + " WHERE c.match_id = :m").bind("m", matchId)
                .map(r -> r.get("id", Integer.class)).all().buffer(5000)
                .concatMap(chunk -> engine.block(matchId, chunk, true)).then();
    }

    public Mono<Long> reconcile(long matchId) {
        return db.sql("SELECT seat_id FROM ticket WHERE match_id = :m AND status IN ('VALID', 'USED')").bind("m", matchId)
                .map(r -> r.get("seat_id", Integer.class)).all().buffer(1000)
                .concatMap(chunk -> engine.markSold(matchId, null, chunk)).reduce(0L, Long::sum)
                .flatMap(sold -> freeCancelled(matchId).then(closeAgain(matchId)).thenReturn(sold));
    }
}
