package io.github.makkesamine.blaugrana.booking.order;

import io.github.makkesamine.blaugrana.booking.loyalty.LoyaltyService;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import io.github.makkesamine.blaugrana.common.OrderEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Turns a hold into an order. Everything the order needs (order, items, payment, outbox event) is written
 * in one transaction: either all of it exists or none of it.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public static class HoldGone extends RuntimeException {
        public HoldGone() { super("hold unknown, expired or not yours"); }
    }

    public static class MatchNotOnSale extends RuntimeException {
        public MatchNotOnSale() { super("match is not on sale"); }
    }

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final PaymentGateway gateway;
    private final OrderEvents events;
    private final boolean demoScenarios;
    private final LoyaltyService loyalty;

    public OrderService(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, PaymentGateway gateway, OrderEvents events,
            LoyaltyService loyalty,
            @org.springframework.beans.factory.annotation.Value("${blaugrana.payment.demo-scenarios:false}") boolean demoScenarios) {
        this.demoScenarios = demoScenarios;
        this.loyalty = loyalty;
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.gateway = gateway;
        this.events = events;
    }

    public Mono<OrderView> create(UUID user, long matchId, String holdId, String idempotencyKey, String scenario) {
        String key = user + ":" + (idempotencyKey == null || idempotencyKey.isBlank() ? holdId : idempotencyKey);
        return findByKey(key).map(OrderView::replay).switchIfEmpty(Mono.defer(() -> createNew(user, matchId, holdId, key, demoScenarios ? scenario : null)));
    }

    private Mono<OrderView> createNew(UUID user, long matchId, String holdId, String key, String scenario) {
        return db.sql("SELECT status, sale_opens_at <= now() AS open FROM match WHERE id = :m").bind("m", matchId)
                .map(r -> r.get("status", String.class).equals("ON_SALE") && Boolean.TRUE.equals(r.get("open", Boolean.class)))
                .one().filter(Boolean::booleanValue).switchIfEmpty(Mono.error(new MatchNotOnSale()))
                .then(engine.holdInfo(matchId, user, holdId)).switchIfEmpty(Mono.error(new HoldGone()))
                .flatMap(info -> prices(matchId, info.seats()).zipWith(loyalty.discountPercent(user)).flatMap(priced -> {
                    Map<Integer, Integer> base = priced.getT1();
                    // the discount is decided here, by the server, from the purchases already paid
                    Map<Integer, Integer> prices = new java.util.HashMap<>();
                    base.forEach((seat, cents) -> prices.put(seat, LoyaltyService.discounted(cents, priced.getT2())));
                    int discount = base.values().stream().mapToInt(Integer::intValue).sum()
                            - prices.values().stream().mapToInt(Integer::intValue).sum();
                    UUID orderId = UUID.randomUUID();
                    String paymentRef = "pay_" + UUID.randomUUID();
                    int total = prices.values().stream().mapToInt(Integer::intValue).sum();
                    Mono<OrderView> write = db.sql("INSERT INTO orders (id, match_id, user_id, status, total_cents, discount_cents, idempotency_key, hold_id)"
                                    + " VALUES (:id, :m, :u, 'CREATED', :t, :d, :k, :h)")
                            .bind("id", orderId).bind("m", matchId).bind("u", user).bind("t", total).bind("d", discount).bind("k", key).bind("h", holdId)
                            .fetch().rowsUpdated()
                            .thenMany(Flux.fromIterable(info.seats()).concatMap(seat -> db
                                    .sql("INSERT INTO order_item (order_id, seat_id, price_cents) VALUES (:o, :s, :p)")
                                    .bind("o", orderId).bind("s", seat).bind("p", prices.get(seat)).fetch().rowsUpdated()))
                            .then(db.sql("INSERT INTO payment (order_id, provider_ref, status) VALUES (:o, :r, 'PENDING')")
                                    .bind("o", orderId).bind("r", paymentRef).fetch().rowsUpdated())
                            .then(events.record("order.created", orderId, matchId, user, info.seats(), total))
                            .thenReturn(new OrderView(orderId, matchId, "CREATED", total, discount,
                                    info.seats().stream().map(s -> new OrderView.Item(s, prices.get(s))).toList(), false));
                    // detached before the order is written: from here on, another choice by this user leaves these seats alone
                    return engine.detach(matchId, user, holdId)
                            .then(tx.transactional(write).onErrorResume(e -> engine.attach(matchId, user, holdId).then(Mono.error(e))))
                            .flatMap(view -> gateway.requestPayment(paymentRef, orderId, total, scenario)
                                    .onErrorResume(e -> {
                                        log.warn("payment request failed for order {}: {}", orderId, e.toString());
                                        return Mono.empty();
                                    })
                                    .thenReturn(view));
                }));
    }

    private Mono<Map<Integer, Integer>> prices(long matchId, List<Integer> seats) {
        List<String> placeholders = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) placeholders.add(":s" + i);
        DatabaseClient.GenericExecuteSpec spec = db.sql("SELECT s.id AS seat, p.amount_cents AS cents FROM seat s"
                        + " JOIN price p ON p.zone_id = s.zone_id AND p.match_id = :m WHERE s.id IN (" + String.join(",", placeholders) + ")")
                .bind("m", matchId);
        for (int i = 0; i < seats.size(); i++) spec = spec.bind("s" + i, seats.get(i));
        return spec.map(r -> Map.entry(r.get("seat", Integer.class), r.get("cents", Integer.class))).all()
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .flatMap(m -> m.size() == seats.size() ? Mono.just(m) : Mono.error(new HoldGone()));
    }

    private Mono<OrderView> findByKey(String key) {
        return db.sql("SELECT id FROM orders WHERE idempotency_key = :k").bind("k", key).map(r -> r.get("id", UUID.class)).one()
                .flatMap(this::load);
    }

    public Mono<OrderView> get(UUID user, UUID orderId) {
        return db.sql("SELECT id FROM orders WHERE id = :o AND user_id = :u").bind("o", orderId).bind("u", user)
                .map(r -> r.get("id", UUID.class)).one().flatMap(this::load);
    }

    private Mono<OrderView> load(UUID orderId) {
        return db.sql("SELECT match_id, status, total_cents, discount_cents FROM orders WHERE id = :o").bind("o", orderId)
                .map(r -> new Object[] {r.get("match_id", Long.class), r.get("status", String.class), r.get("total_cents", Integer.class),
                        r.get("discount_cents", Integer.class)})
                .one().flatMap(o -> db.sql("SELECT seat_id, price_cents FROM order_item WHERE order_id = :o ORDER BY seat_id").bind("o", orderId)
                        .map(r -> new OrderView.Item(r.get("seat_id", Integer.class), r.get("price_cents", Integer.class))).all().collectList()
                        .map(items -> new OrderView(orderId, (Long) o[0], (String) o[1], (Integer) o[2], (Integer) o[3], items, false)));
    }

    public record TicketView(UUID id, UUID orderId, long matchId, int seatId, String status, String qrToken, String holderName,
            String home, String away, java.time.OffsetDateTime kickoff, String competition) {}

    public Flux<TicketView> tickets(UUID user) {
        return db.sql("SELECT t.id, t.order_id, t.match_id, t.seat_id, t.status, t.qr_token, t.holder_name,"
                        + " m.home, m.away, m.kickoff, m.competition FROM ticket t"
                        + " JOIN orders o ON o.id = t.order_id JOIN match m ON m.id = t.match_id WHERE o.user_id = :u AND t.status <> 'CANCELED' ORDER BY t.issued_at, t.seat_id")
                .bind("u", user)
                .map(r -> new TicketView(r.get("id", UUID.class), r.get("order_id", UUID.class), r.get("match_id", Long.class),
                        r.get("seat_id", Integer.class), r.get("status", String.class), r.get("qr_token", String.class),
                        r.get("holder_name", String.class), r.get("home", String.class), r.get("away", String.class),
                        r.get("kickoff", java.time.OffsetDateTime.class), r.get("competition", String.class)))
                .all();
    }
}
