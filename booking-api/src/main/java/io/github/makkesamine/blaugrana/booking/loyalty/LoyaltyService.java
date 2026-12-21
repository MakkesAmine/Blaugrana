package io.github.makkesamine.blaugrana.booking.loyalty;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * The loyalty programme. A tier is never stored: it is counted from the paid orders of the last 365 days, so a
 * cancellation, a refund or a replayed event cannot leave it wrong. Only "secured" matches count, those the owner can
 * no longer cancel (inside the 24 h cut-off, played, or part of a season pass): otherwise one could buy three distant
 * matches, take the discount on a fourth and cancel the three.
 */
@Service
public class LoyaltyService {

    /** A tier starts at {@code matches} different matches bought within the period. */
    public record Tier(String code, String name, int matches, int discountPercent) {}

    public record Gift(String code, String label, String tier, int matches) {}

    public static final List<Tier> TIERS = List.of(
            new Tier("CULER", "Culer", 0, 0),
            new Tier("BLAUGRANA", "Blaugrana", 3, 5),
            new Tier("GOLD", "Gold", 8, 10),
            new Tier("LEGEND", "Legend", 14, 15));

    public static final List<Gift> GIFTS = List.of(
            new Gift("SCARF", "Supporter scarf", "BLAUGRANA", 3),
            new Gift("SHIRT", "Season shirt", "GOLD", 8),
            new Gift("TOUR", "Stadium tour for two", "LEGEND", 14));

    public static final String SEASON = "2026-27";
    private static final SecureRandom RANDOM = new SecureRandom();

    public static class GiftRefused extends RuntimeException {
        public final String reason;
        public GiftRefused(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    public record Month(String month, long orders, long tickets, long spentCents) {}

    public record GiftState(String code, String label, String tier, int matches, String status, String voucher) {}

    public record Summary(String tier, String tierName, int discountPercent, long matches, long securedMatches, long tickets, long spentCents,
            long savedCents, String nextTier, Long matchesToNext, List<Tier> tiers, List<GiftState> gifts, List<Month> history) {}

    private final DatabaseClient db;

    public LoyaltyService(DatabaseClient db) {
        this.db = db;
    }

    public static Tier tierFor(long matches) {
        Tier found = TIERS.get(0);
        for (Tier t : TIERS) {
            if (matches >= t.matches()) found = t;
        }
        return found;
    }

    /** Rounded down to the cent, never below one cent. */
    public static int discounted(int cents, int percent) {
        return Math.max(1, (int) ((long) cents * (100 - percent) / 100));
    }

    private static final String PAID_LAST_YEAR = " FROM orders o JOIN match m ON m.id = o.match_id"
            + " WHERE o.user_id = :u AND o.status = 'PAID' AND o.created_at > now() - interval '365 days'";

    private static final String SECURED = "count(DISTINCT o.match_id) FILTER (WHERE m.kickoff - interval '24 hours' < now()"
            + " OR o.season_pass_id IS NOT NULL)";

    private static final String TICKETS = "coalesce(sum((SELECT count(*) FROM order_item i WHERE i.order_id = o.id)), 0)::bigint";

    public Mono<Integer> discountPercent(UUID user) {
        return db.sql("SELECT " + SECURED + " AS n" + PAID_LAST_YEAR).bind("u", user)
                .map(r -> r.get("n", Long.class)).one().map(n -> tierFor(n).discountPercent());
    }

    private record Totals(long matches, long secured, long tickets, long spent, long saved) {}

    private Mono<Totals> totals(UUID user) {
        return db.sql("SELECT count(DISTINCT o.match_id) AS matches,"
                        + " " + SECURED + " AS secured,"
                        + " " + TICKETS + " AS tickets,"
                        + " coalesce(sum(o.total_cents), 0)::bigint AS spent, coalesce(sum(o.discount_cents), 0)::bigint AS saved" + PAID_LAST_YEAR)
                .bind("u", user)
                .map(r -> new Totals(r.get("matches", Long.class), r.get("secured", Long.class), r.get("tickets", Long.class),
                        r.get("spent", Long.class), r.get("saved", Long.class)))
                .one();
    }

    private Mono<List<Month>> history(UUID user) {
        return db.sql("SELECT to_char(date_trunc('month', o.created_at), 'YYYY-MM') AS month, count(*) AS orders,"
                        + " " + TICKETS + " AS tickets,"
                        + " coalesce(sum(o.total_cents), 0)::bigint AS spent" + PAID_LAST_YEAR + " GROUP BY 1 ORDER BY 1")
                .bind("u", user)
                .map(r -> new Month(r.get("month", String.class), r.get("orders", Long.class), r.get("tickets", Long.class),
                        r.get("spent", Long.class)))
                .all().collectList();
    }

    private record Claim(String reward, String voucher) {}

    private Mono<List<Claim>> claims(UUID user) {
        return db.sql("SELECT reward, voucher FROM reward_claim WHERE user_id = :u AND season = :s").bind("u", user).bind("s", SEASON)
                .map(r -> new Claim(r.get("reward", String.class), r.get("voucher", String.class))).all().collectList();
    }

    public Mono<Summary> summary(UUID user) {
        return totals(user).flatMap(t -> history(user).zipWith(claims(user)).map(h -> {
            Tier tier = tierFor(t.secured());
            Tier next = TIERS.stream().filter(x -> x.matches() > t.secured()).findFirst().orElse(null);
            List<GiftState> gifts = new ArrayList<>();
            for (Gift g : GIFTS) {
                String voucher = h.getT2().stream().filter(c -> c.reward().equals(g.code())).map(Claim::voucher).findFirst().orElse(null);
                String status = voucher != null ? "CLAIMED" : t.secured() >= g.matches() ? "AVAILABLE" : "LOCKED";
                gifts.add(new GiftState(g.code(), g.label(), g.tier(), g.matches(), status, voucher));
            }
            return new Summary(tier.code(), tier.name(), tier.discountPercent(), t.matches(), t.secured(), t.tickets(), t.spent(), t.saved(),
                    next == null ? null : next.name(), next == null ? null : next.matches() - t.secured(), TIERS, gifts, h.getT1());
        }));
    }

    /** The unique key (user, gift, season) makes a double claim impossible; asking again returns the same voucher. */
    public Mono<String> claim(UUID user, String code) {
        Gift gift = GIFTS.stream().filter(g -> g.code().equals(code)).findFirst().orElse(null);
        if (gift == null) return Mono.error(new GiftRefused("UNKNOWN_GIFT"));
        byte[] raw = new byte[6];
        RANDOM.nextBytes(raw);
        String voucher = gift.code() + "-" + HexFormat.of().withUpperCase().formatHex(raw);
        return totals(user).flatMap(t -> t.secured() < gift.matches()
                ? Mono.error(new GiftRefused("NOT_EARNED"))
                : db.sql("INSERT INTO reward_claim (user_id, reward, season, voucher) VALUES (:u, :r, :s, :v)"
                                + " ON CONFLICT (user_id, reward, season) DO NOTHING")
                        .bind("u", user).bind("r", code).bind("s", SEASON).bind("v", voucher)
                        .fetch().rowsUpdated()
                        .then(db.sql("SELECT voucher FROM reward_claim WHERE user_id = :u AND reward = :r AND season = :s")
                                .bind("u", user).bind("r", code).bind("s", SEASON).map(r -> r.get("voucher", String.class)).one()));
    }
}
