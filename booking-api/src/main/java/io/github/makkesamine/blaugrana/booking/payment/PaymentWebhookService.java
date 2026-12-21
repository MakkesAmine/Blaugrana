package io.github.makkesamine.blaugrana.booking.payment;

import io.github.makkesamine.blaugrana.booking.order.OrderEvents;
import io.github.makkesamine.blaugrana.booking.pass.SeasonPassService;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import io.github.makkesamine.blaugrana.common.WebhookSignature;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the signed payment result. Rules, in order: the signature must be valid and recent; an event
 * already seen is ignored; a successful payment inserts the tickets in ONE transaction. If the database
 * refuses a ticket (the seat was sold meanwhile), nothing is kept: the order fails, the payment is
 * refunded and the incident is counted. The unique ticket per (match, seat) is the last line of defence.
 */
@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static class InvalidSignature extends RuntimeException {
        public InvalidSignature() { super("invalid webhook signature"); }
    }

    public enum Result { PAID, FAILED, REFUNDED, CONFLICT, DUPLICATE, UNKNOWN_ORDER }

    private record Event(String eventId, String paymentRef, UUID orderId, int amountCents, String status) {}

    private record Order(String status, UUID user, long matchId, int total, String holdId, List<Integer> seats) {}

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final PaymentGateway gateway;
    private final OrderEvents events;
    private final Clock clock;
    private final String secret;
    private final Counter doubleSalePrevented;
    private final SeasonPassService passes;

    public PaymentWebhookService(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, PaymentGateway gateway,
            OrderEvents events, Clock clock, PaymentProperties props, MeterRegistry meters,
            SeasonPassService passes) {
        this.passes = passes;
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.gateway = gateway;
        this.events = events;
        this.clock = clock;
        this.secret = props.webhookSecret();
        this.doubleSalePrevented = Counter.builder("blaugrana.double_sale.prevented")
                .description("Payments refused because the database already had a ticket for the seat").register(meters);
    }

    public Mono<Result> handle(String body, String signatureHeader) {
        if (!WebhookSignature.verify(secret, signatureHeader, body, clock.instant())) {
            return Mono.error(new InvalidSignature());
        }
        Event event;
        try {
            JsonNode n = JSON.readTree(body);
            event = new Event(n.get("eventId").asString(), n.get("paymentRef").asString(), UUID.fromString(n.get("orderId").asString()),
                    n.get("amountCents").asInt(), n.get("status").asString());
        } catch (RuntimeException e) {
            return Mono.error(new IllegalArgumentException("malformed webhook"));
        }
        if (event.paymentRef().startsWith(SeasonPassService.REF_PREFIX)) { // the id carried is then the pass, not an order
            return passes.settle(event.eventId(), event.orderId(), event.amountCents(), event.status().equals("SUCCEEDED"))
                    .map(r -> switch (r) {
                        case ACTIVE -> Result.PAID;
                        case FAILED -> Result.FAILED;
                        case REFUNDED -> Result.REFUNDED;
                        case DUPLICATE -> Result.DUPLICATE;
                        case UNKNOWN -> Result.UNKNOWN_ORDER;
                    });
        }
        Mono<Outcome> attempt = tx.transactional(process(event));
        return attempt
                .onErrorResume(DataIntegrityViolationException.class, e -> {
                    log.warn("seat already sold for order {}: {}", event.orderId(), e.getMessage());
                    doubleSalePrevented.increment();
                    return tx.transactional(compensate(event));
                })
                .flatMap(this::afterCommit);
    }

    /** What to do once the transaction is committed (Redis and the payment provider are not part of it). */
    private record Outcome(Result result, UUID user, long matchId, String holdId, List<Integer> seats, String paymentRef) {
        static Outcome of(Result r) { return new Outcome(r, null, 0, null, List.of(), null); }
    }

    private Mono<Outcome> process(Event e) {
        return db.sql("INSERT INTO processed_event (consumer, event_id) VALUES ('payment-webhook', :e) ON CONFLICT DO NOTHING")
                .bind("e", e.eventId()).fetch().rowsUpdated()
                .flatMap(inserted -> inserted == 0 ? Mono.just(Outcome.of(Result.DUPLICATE)) : lockOrder(e).flatMap(o -> decide(e, o))
                        .defaultIfEmpty(Outcome.of(Result.UNKNOWN_ORDER)));
    }

    private Mono<Order> lockOrder(Event e) {
        return db.sql("SELECT status, user_id, match_id, total_cents, hold_id FROM orders WHERE id = :o FOR UPDATE").bind("o", e.orderId())
                .map(r -> new Object[] {r.get("status", String.class), r.get("user_id", UUID.class), r.get("match_id", Long.class),
                        r.get("total_cents", Integer.class), r.get("hold_id", String.class)})
                .one().flatMap(r -> db.sql("SELECT seat_id FROM order_item WHERE order_id = :o ORDER BY seat_id").bind("o", e.orderId())
                        .map(x -> x.get("seat_id", Integer.class)).all().collectList()
                        .map(seats -> new Order((String) r[0], (UUID) r[1], (Long) r[2], (Integer) r[3], (String) r[4], seats)));
    }

    private Mono<Outcome> decide(Event e, Order o) {
        boolean paid = e.status().equals("SUCCEEDED") && e.amountCents() == o.total();
        if (!paid) {
            if (!o.status().equals("CREATED")) return Mono.just(Outcome.of(Result.FAILED));
            return setOrder(e, o, "FAILED", "FAILED", "order.failed").thenReturn(outcome(Result.FAILED, e, o));
        }
        if (!o.status().equals("CREATED")) { // paid after the order expired or was cancelled: give the money back
            return setPayment(e, "REFUNDED").then(events.record("order.refunded", e.orderId(), o.matchId(), o.user(), o.seats(), o.total()))
                    .thenReturn(outcome(Result.REFUNDED, e, o));
        }
        return Flux.fromIterable(o.seats()).concatMap(seat -> db
                        .sql("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (:m, :s, :o, :n)")
                        .bind("m", o.matchId()).bind("s", seat).bind("o", e.orderId()).bind("n", UUID.randomUUID().toString())
                        .fetch().rowsUpdated())
                .then(setOrder(e, o, "PAID", "SUCCEEDED", "order.paid"))
                .thenReturn(outcome(Result.PAID, e, o));
    }

    /** Runs after a refused ticket: the first transaction was rolled back, so everything is written again. */
    private Mono<Outcome> compensate(Event e) {
        return db.sql("INSERT INTO processed_event (consumer, event_id) VALUES ('payment-webhook', :e) ON CONFLICT DO NOTHING")
                .bind("e", e.eventId()).fetch().rowsUpdated()
                .then(lockOrder(e))
                .flatMap(o -> setOrder(e, o, "FAILED", "REFUNDED", "order.refunded").thenReturn(outcome(Result.CONFLICT, e, o)));
    }

    private Outcome outcome(Result r, Event e, Order o) {
        return new Outcome(r, o.user(), o.matchId(), o.holdId(), o.seats(), e.paymentRef());
    }

    private Mono<Void> setOrder(Event e, Order o, String orderStatus, String paymentStatus, String eventType) {
        return db.sql("UPDATE orders SET status = :s, updated_at = now() WHERE id = :o AND status = 'CREATED'")
                .bind("s", orderStatus).bind("o", e.orderId()).fetch().rowsUpdated()
                .then(setPayment(e, paymentStatus))
                .then(events.record(eventType, e.orderId(), o.matchId(), o.user(), o.seats(), o.total()));
    }

    private Mono<Void> setPayment(Event e, String status) {
        return db.sql("UPDATE payment SET status = :s WHERE order_id = :o").bind("s", status).bind("o", e.orderId())
                .fetch().rowsUpdated().then();
    }

    private Mono<Result> afterCommit(Outcome out) {
        Mono<?> sideEffects = switch (out.result()) {
            case PAID -> engine.markSold(out.matchId(), out.holdId(), out.seats());
            case FAILED -> engine.release(out.matchId(), out.user(), out.holdId());
            case REFUNDED, CONFLICT -> reconcile(out).then(gateway.refund(out.paymentRef()).onErrorResume(x -> Mono.empty()));
            default -> Mono.empty();
        };
        return sideEffects.onErrorResume(x -> {
            log.warn("after-commit step failed for {}: {} (the periodic reconciliation will repair Redis)", out.result(), x.toString());
            return Mono.empty();
        }).then(Mono.just(out.result()));
    }

    /** Redis may not know a seat is sold (it was flushed or restarted): the database is the truth. */
    private Mono<Void> reconcile(Outcome out) {
        List<String> placeholders = out.seats().stream().map(s -> ":s" + s).toList();
        DatabaseClient.GenericExecuteSpec spec = db.sql("SELECT seat_id FROM ticket WHERE match_id = :m AND status <> 'CANCELED' AND seat_id IN ("
                + String.join(",", placeholders) + ")").bind("m", out.matchId());
        for (int s : out.seats()) spec = spec.bind("s" + s, s);
        return spec.map(r -> r.get("seat_id", Integer.class)).all().collectList()
                .flatMap(sold -> sold.isEmpty() ? Mono.empty() : engine.markSold(out.matchId(), out.holdId(), sold))
                .then(out.holdId() == null ? Mono.empty() : engine.release(out.matchId(), out.user(), out.holdId()))
                .then();
    }
}
