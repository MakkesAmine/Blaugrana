package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

/**
 * Cancels an order. The database changes (tickets, order, payment, outbox event) are one transaction that
 * locks the order, so it cannot interleave with the payment webhook. Giving the money back and freeing the
 * seats come after the commit; both can safely be repeated.
 */
@Service
public class CancellationService {

    private static final Logger log = LoggerFactory.getLogger(CancellationService.class);

    public static class NotCancellable extends RuntimeException {
        public final String reason;
        public NotCancellable(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    /** Who asks: the owner is bound by the cut-off; closing an account or cancelling a match is not. */
    public enum Why { OWNER, ACCOUNT_CLOSED, MATCH_CANCELED }

    private record Locked(String status, UUID user, long matchId, int total, String holdId, OffsetDateTime kickoff, String paymentRef, boolean pass) {}

    private record Done(boolean wasPaid, Locked order, List<Integer> seats) {}

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final PaymentGateway gateway;
    private final OrderEvents events;
    private final Clock clock;
    private final Duration cutoff;

    public CancellationService(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, PaymentGateway gateway,
            OrderEvents events, Clock clock, @Value("${blaugrana.order.cancel-cutoff:PT24H}") Duration cutoff) {
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.gateway = gateway;
        this.events = events;
        this.clock = clock;
        this.cutoff = cutoff;
    }

    /** Empty if the order does not exist or belongs to someone else. Cancelling twice changes nothing. */
    public Mono<UUID> cancel(UUID user, UUID orderId, Why why) {
        Mono<Done> work = lock(user, orderId).flatMap(o -> switch (o.status()) {
            case "CANCELED" -> Mono.just(new Done(false, o, List.of()));
            case "CREATED" -> seats(orderId).flatMap(seats -> apply(orderId, o, seats, false));
            case "PAID" -> why == Why.OWNER && o.pass()
                    ? Mono.error(new NotCancellable("SEASON_PASS"))
                    : why == Why.OWNER && o.kickoff().toInstant().minus(cutoff).isBefore(clock.instant())
                    ? Mono.error(new NotCancellable("TOO_LATE"))
                    : seats(orderId).flatMap(seats -> apply(orderId, o, seats, true));
            default -> Mono.error(new NotCancellable("NOT_CANCELLABLE"));
        });
        return tx.transactional(work).flatMap(done -> afterCommit(done).thenReturn(orderId));
    }

    private Mono<Locked> lock(UUID user, UUID orderId) {
        return db.sql("SELECT o.status, o.user_id, o.match_id, o.total_cents, o.hold_id, m.kickoff, p.provider_ref, o.season_pass_id IS NOT NULL AS pass"
                        + " FROM orders o JOIN match m ON m.id = o.match_id JOIN payment p ON p.order_id = o.id"
                        + " WHERE o.id = :o AND o.user_id = :u FOR UPDATE OF o")
                .bind("o", orderId).bind("u", user)
                .map(r -> new Locked(r.get("status", String.class), r.get("user_id", UUID.class), r.get("match_id", Long.class),
                        r.get("total_cents", Integer.class), r.get("hold_id", String.class), r.get("kickoff", OffsetDateTime.class),
                        r.get("provider_ref", String.class), Boolean.TRUE.equals(r.get("pass", Boolean.class))))
                .one();
    }

    private Mono<List<Integer>> seats(UUID orderId) {
        return db.sql("SELECT seat_id FROM order_item WHERE order_id = :o ORDER BY seat_id").bind("o", orderId)
                .map(r -> r.get("seat_id", Integer.class)).all().collectList();
    }

    private Mono<Done> apply(UUID orderId, Locked o, List<Integer> seats, boolean paid) {
        // a ticket already used at the gate cannot be refunded
        Mono<Void> used = db.sql("SELECT count(*) AS n FROM ticket WHERE order_id = :o AND status = 'USED'").bind("o", orderId)
                .map(r -> r.get("n", Long.class)).one()
                .flatMap(n -> n > 0 ? Mono.error(new NotCancellable("TICKET_USED")) : Mono.empty());
        return used
                .then(db.sql("UPDATE ticket SET status = 'CANCELED' WHERE order_id = :o AND status = 'VALID'").bind("o", orderId).fetch().rowsUpdated())
                .then(db.sql("UPDATE orders SET status = 'CANCELED', updated_at = now() WHERE id = :o").bind("o", orderId).fetch().rowsUpdated())
                .then(db.sql("UPDATE payment SET status = :s WHERE order_id = :o").bind("s", paid ? "REFUNDED" : "FAILED").bind("o", orderId)
                        .fetch().rowsUpdated())
                .then(events.record("order.canceled", orderId, o.matchId(), o.user(), seats, o.total()))
                .thenReturn(new Done(paid, o, seats));
    }

    private Mono<Void> afterCommit(Done d) {
        if (d.seats().isEmpty()) return Mono.empty();
        Locked o = d.order();
        Mono<?> effects = d.wasPaid()
                ? engine.unsell(o.matchId(), d.seats()).then(gateway.refund(o.paymentRef()))
                : engine.release(o.matchId(), o.user(), o.holdId());
        return effects.then().onErrorResume(e -> {
            log.warn("after-cancel step failed for match {}: {} (reconciliation repairs Redis)", o.matchId(), e.toString());
            return Mono.empty();
        });
    }
}
