package io.github.makkesamine.blaugrana.booking.pass;

import io.github.makkesamine.blaugrana.booking.loyalty.LoyaltyService;
import io.github.makkesamine.blaugrana.booking.order.OrderEvents;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import io.github.makkesamine.blaugrana.booking.reservation.ReserveOutcome;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * A season pass is one seat for every remaining league match, paid once.
 * <p>
 * Redis keys of different matches cannot be changed by one script, so the seat is reserved match by match and
 * everything is released if one refuses. When the payment succeeds, one transaction writes an ordinary order,
 * payment row and ticket per match: the unique ticket per (match, seat) still forbids a double sale.
 */
@Service
public class SeasonPassService {

    private static final Logger log = LoggerFactory.getLogger(SeasonPassService.class);
    /** Cheaper than buying the matches one by one; the loyalty discount is not added on top. */
    public static final int DISCOUNT_PERCENT = 25;
    public static final String REF_PREFIX = "pass_";
    /** Buyers choose at random among this many of the best free seats, so that they rarely try the same one. */
    private static final int POOL = 600;
    private static final int CANDIDATES = 20;

    public static class Refused extends RuntimeException {
        public final String reason;
        public Refused(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    public record Match(long id, String away, OffsetDateTime kickoff) {}

    public record Zone(String zone, int priceCents, int singlePriceCents) {}

    public record Offer(String season, int discountPercent, List<Match> matches, List<Zone> zones) {}

    public record Pass(UUID id, String season, int seatId, int priceCents, String status, int matches) {}

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ReservationEngine engine;
    private final PaymentGateway gateway;
    private final OrderEvents events;

    public SeasonPassService(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, PaymentGateway gateway, OrderEvents events) {
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.gateway = gateway;
        this.events = events;
    }

    private Mono<List<Match>> remaining() {
        return db.sql("SELECT id, away, kickoff FROM match WHERE competition = 'La Liga' AND status = 'ON_SALE'"
                        + " AND sale_opens_at <= now() AND kickoff > now() + interval '1 hour' AND queue_mode = 'OFF' ORDER BY kickoff")
                .map(r -> new Match(r.get("id", Long.class), r.get("away", String.class), r.get("kickoff", OffsetDateTime.class)))
                .all().collectList();
    }

    private static String in(List<Match> matches) {
        return String.join(",", matches.stream().map(m -> Long.toString(m.id())).toList()); // numbers read from the database
    }

    /** zone code -> sum of the single-match prices */
    private Mono<Map<String, Integer>> singlePrices(List<Match> matches) {
        return db.sql("SELECT z.code, sum(p.amount_cents)::int AS total FROM price p JOIN zone z ON z.id = p.zone_id WHERE p.match_id IN ("
                        + in(matches) + ") GROUP BY z.code ORDER BY total DESC, z.code")
                .map(r -> Map.entry(r.get("code", String.class), r.get("total", Integer.class))).all().collectList()
                .map(list -> {
                    Map<String, Integer> prices = new LinkedHashMap<>();
                    list.forEach(e -> prices.put(e.getKey(), e.getValue()));
                    return prices;
                });
    }

    public Mono<Offer> offer() {
        return remaining().flatMap(matches -> matches.isEmpty()
                ? Mono.just(new Offer(LoyaltyService.SEASON, DISCOUNT_PERCENT, List.of(), List.of()))
                : singlePrices(matches).map(prices -> new Offer(LoyaltyService.SEASON, DISCOUNT_PERCENT, matches, prices.entrySet().stream()
                        .map(e -> new Zone(e.getKey(), LoyaltyService.discounted(e.getValue(), DISCOUNT_PERCENT), e.getValue())).toList())));
    }

    public Flux<Pass> mine(UUID user) {
        return db.sql("SELECT p.id, p.season, p.seat_id, p.price_cents, p.status,"
                        + " (SELECT count(*)::int FROM orders o WHERE o.season_pass_id = p.id AND o.status = 'PAID') AS matches"
                        + " FROM season_pass p WHERE p.user_id = :u ORDER BY p.created_at DESC")
                .bind("u", user)
                .map(r -> new Pass(r.get("id", UUID.class), r.get("season", String.class), r.get("seat_id", Integer.class),
                        r.get("price_cents", Integer.class), r.get("status", String.class), r.get("matches", Integer.class)))
                .all();
    }

    /** Free seats of the zone in every remaining match, front rows first; a random handful of the best. */
    private Mono<List<Integer>> candidates(String zone, List<Match> matches) {
        String ids = in(matches);
        return db.sql("SELECT s.id FROM seat s JOIN zone z ON z.id = s.zone_id WHERE z.code = :z"
                        + " AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.seat_id = s.id AND t.status <> 'CANCELED' AND t.match_id IN (" + ids + "))"
                        + " AND NOT EXISTS (SELECT 1 FROM closure c WHERE c.tier = s.tier AND c.side = s.side AND c.sector = s.sector"
                        + " AND c.match_id IN (" + ids + "))"
                        + " AND NOT EXISTS (SELECT 1 FROM season_pass p WHERE p.seat_id = s.id AND p.status IN ('PENDING', 'ACTIVE'))"
                        + " ORDER BY s.row_no, s.sector, s.seat_no LIMIT " + POOL)
                .bind("z", zone).map(r -> r.get("id", Integer.class)).all().collectList()
                .map(all -> {
                    List<Integer> pool = new ArrayList<>(all);
                    Collections.shuffle(pool, ThreadLocalRandom.current());
                    return pool.subList(0, Math.min(CANDIDATES, pool.size()));
                });
    }

    private record Found(int seat, Map<Long, String> holds) {}

    public Mono<Pass> buy(UUID user, String zone, String scenario) {
        return db.sql("SELECT count(*) AS n FROM season_pass WHERE user_id = :u AND season = :s AND status IN ('PENDING', 'ACTIVE')")
                .bind("u", user).bind("s", LoyaltyService.SEASON).map(r -> r.get("n", Long.class)).one()
                .flatMap(n -> n > 0 ? Mono.<List<Match>>error(new Refused("ALREADY_HAS_PASS")) : remaining())
                .flatMap(matches -> matches.isEmpty()
                        ? Mono.<Pass>error(new Refused("NO_MATCH_LEFT"))
                        : singlePrices(matches).flatMap(prices -> buy(user, zone, scenario, matches, prices)));
    }

    private Mono<Pass> buy(UUID user, String zone, String scenario, List<Match> matches, Map<String, Integer> prices) {
        Integer single = prices.get(zone);
        if (single == null) return Mono.error(new Refused("UNKNOWN_ZONE"));
        UUID passId = UUID.randomUUID();
        int total = LoyaltyService.discounted(single, DISCOUNT_PERCENT);
        return candidates(zone, matches).flatMapMany(Flux::fromIterable)
                .concatMap(seat -> reserveEverywhere(passId, seat, matches).map(holds -> new Found(seat, holds)))
                .next()
                .switchIfEmpty(Mono.error(new Refused("NO_SEAT_FOR_ALL_MATCHES")))
                .flatMap(found -> write(passId, user, found, total, scenario)
                        .thenReturn(new Pass(passId, LoyaltyService.SEASON, found.seat(), total, "PENDING", matches.size())));
    }

    /** All matches or none: empty if one of them refuses the seat. */
    private Mono<Map<Long, String>> reserveEverywhere(UUID passId, int seat, List<Match> matches) {
        Map<Long, String> holds = new LinkedHashMap<>();
        return Flux.fromIterable(matches)
                .concatMap(m -> engine.reserve(m.id(), passId, List.of(seat), null).map(outcome -> {
                    if (outcome instanceof ReserveOutcome.Held held) {
                        holds.put(m.id(), held.holdId());
                        return true;
                    }
                    return false;
                }))
                .takeUntil(ok -> !ok).all(ok -> ok)
                .onErrorResume(e -> release(passId, holds).then(Mono.error(e)))
                .flatMap(all -> all ? Mono.just(holds) : release(passId, holds).then(Mono.empty()));
    }

    private Mono<Void> release(UUID passId, Map<Long, String> holds) {
        return Flux.fromIterable(holds.entrySet())
                .concatMap(h -> engine.release(h.getKey(), passId, h.getValue()).onErrorResume(e -> Mono.empty())).then();
    }

    static String encode(Map<Long, String> holds) {
        return String.join(",", holds.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).toList());
    }

    static Map<Long, String> decode(String holds) {
        Map<Long, String> map = new LinkedHashMap<>();
        for (String part : holds.split(",")) {
            int colon = part.indexOf(':');
            if (colon > 0) map.put(Long.parseLong(part.substring(0, colon)), part.substring(colon + 1));
        }
        return map;
    }

    private Mono<Void> write(UUID passId, UUID user, Found found, int total, String scenario) {
        String ref = REF_PREFIX + UUID.randomUUID();
        return db.sql("INSERT INTO season_pass (id, user_id, season, seat_id, price_cents, status, provider_ref, holds)"
                        + " VALUES (:i, :u, :s, :seat, :p, 'PENDING', :r, :h)")
                .bind("i", passId).bind("u", user).bind("s", LoyaltyService.SEASON).bind("seat", found.seat()).bind("p", total)
                .bind("r", ref).bind("h", encode(found.holds())).fetch().rowsUpdated()
                // two buyers of the same seat, or one buyer twice: the unique indexes refuse the second
                .onErrorResume(e -> release(passId, found.holds()).then(Mono.error(
                        e instanceof DataIntegrityViolationException ? new Refused("SEAT_TAKEN") : e)))
                .then(gateway.requestPayment(ref, passId, total, scenario).onErrorResume(e -> {
                    log.warn("payment request failed for season pass {}: {}", passId, e.toString());
                    return Mono.empty();
                }));
    }

    public enum Result { ACTIVE, FAILED, REFUNDED, DUPLICATE, UNKNOWN }

    private record Locked(String status, UUID user, int seat, int total, String ref, Map<Long, String> holds) {}

    private Mono<Locked> lock(UUID passId) {
        return db.sql("SELECT status, user_id, seat_id, price_cents, provider_ref, holds FROM season_pass WHERE id = :i FOR UPDATE")
                .bind("i", passId)
                .map(r -> new Locked(r.get("status", String.class), r.get("user_id", UUID.class), r.get("seat_id", Integer.class),
                        r.get("price_cents", Integer.class), r.get("provider_ref", String.class), decode(r.get("holds", String.class))))
                .one();
    }

    private Mono<Long> once(String eventId) {
        return db.sql("INSERT INTO processed_event (consumer, event_id) VALUES ('payment-webhook', :e) ON CONFLICT DO NOTHING")
                .bind("e", eventId).fetch().rowsUpdated();
    }

    private record Outcome(Result result, Locked pass) {}

    /** Called by the payment webhook, after the signature has been checked. */
    public Mono<Result> settle(String eventId, UUID passId, int amountCents, boolean succeeded) {
        Mono<Outcome> work = once(eventId).flatMap(fresh -> fresh == 0 ? Mono.just(new Outcome(Result.DUPLICATE, null))
                : lock(passId).flatMap(pass -> decide(passId, pass, amountCents, succeeded))
                        .defaultIfEmpty(new Outcome(Result.UNKNOWN, null)));
        return tx.transactional(work)
                .onErrorResume(DataIntegrityViolationException.class, e -> {
                    log.warn("season pass {}: a seat was already sold, refunding", passId);
                    return tx.transactional(once(eventId).then(lock(passId))
                            .flatMap(pass -> setStatus(passId, "REFUNDED").thenReturn(new Outcome(Result.REFUNDED, pass))));
                })
                .flatMap(out -> afterCommit(passId, out).thenReturn(out.result()));
    }

    private Mono<Outcome> decide(UUID passId, Locked pass, int amountCents, boolean succeeded) {
        boolean paid = succeeded && amountCents == pass.total();
        if (!pass.status().equals("PENDING")) {
            // money received for a pass that expired or was closed meanwhile goes back
            Result result = paid && !pass.status().equals("ACTIVE") ? Result.REFUNDED : Result.DUPLICATE;
            return Mono.just(new Outcome(result, pass));
        }
        if (!paid) return setStatus(passId, "FAILED").thenReturn(new Outcome(Result.FAILED, pass));
        List<Long> ids = new ArrayList<>(pass.holds().keySet());
        int count = ids.size();
        int share = pass.total() / count;
        return Flux.range(0, count)
                // the rounding remainder goes on the first match
                .concatMap(i -> matchOrder(passId, pass, ids.get(i), i == 0 ? pass.total() - share * (count - 1) : share))
                .then(setStatus(passId, "ACTIVE")).thenReturn(new Outcome(Result.ACTIVE, pass));
    }

    private Mono<Void> matchOrder(UUID passId, Locked pass, long match, int cents) {
        UUID order = UUID.randomUUID();
        return db.sql("INSERT INTO orders (id, match_id, user_id, status, total_cents, idempotency_key, season_pass_id)"
                        + " VALUES (:i, :m, :u, 'PAID', :t, :k, :p)")
                .bind("i", order).bind("m", match).bind("u", pass.user()).bind("t", cents).bind("k", passId + ":" + match).bind("p", passId)
                .fetch().rowsUpdated()
                .then(db.sql("INSERT INTO order_item (order_id, seat_id, price_cents) VALUES (:o, :s, :p)")
                        .bind("o", order).bind("s", pass.seat()).bind("p", cents).fetch().rowsUpdated())
                .then(db.sql("INSERT INTO payment (order_id, provider_ref, status) VALUES (:o, :r, 'SUCCEEDED')")
                        .bind("o", order).bind("r", pass.ref() + ":" + match).fetch().rowsUpdated())
                .then(db.sql("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (:m, :s, :o, :n)")
                        .bind("m", match).bind("s", pass.seat()).bind("o", order).bind("n", UUID.randomUUID().toString()).fetch().rowsUpdated())
                .then(events.record("order.paid", order, match, pass.user(), List.of(pass.seat()), cents));
    }

    private Mono<Long> setStatus(UUID passId, String status) {
        return db.sql("UPDATE season_pass SET status = :s WHERE id = :i").bind("s", status).bind("i", passId).fetch().rowsUpdated();
    }

    private Mono<Void> afterCommit(UUID passId, Outcome out) {
        Mono<Void> effects = switch (out.result()) {
            case ACTIVE -> Flux.fromIterable(out.pass().holds().entrySet())
                    .concatMap(h -> engine.markSold(h.getKey(), h.getValue(), List.of(out.pass().seat()))).then();
            case FAILED -> release(passId, out.pass().holds());
            case REFUNDED -> release(passId, out.pass().holds()).then(gateway.refund(out.pass().ref()));
            default -> Mono.empty();
        };
        return effects.onErrorResume(e -> {
            log.warn("after-commit step failed for season pass {}: {} (reconciliation repairs Redis)", passId, e.toString());
            return Mono.empty();
        });
    }

    /** A pass whose payment never answered is given up, so that the seat and the buyer are free again. */
    public Mono<Long> expire(Duration timeout) {
        return db.sql("UPDATE season_pass SET status = 'FAILED' WHERE status = 'PENDING' AND created_at < now() - make_interval(secs => :s)")
                .bind("s", (double) timeout.toMillis() / 1000.0).fetch().rowsUpdated();
    }
}
