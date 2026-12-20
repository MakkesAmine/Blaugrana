package io.github.makkesamine.blaugrana.booking.reservation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Plays a scenario on the real Redis scripts and on a simple model written in plain Java, and compares
 * them after every step. The model says who may hold what; Redis must agree on the answers and on the
 * final state. Any difference is returned as a message.
 */
public final class ModelChecker {

    static final int SEATS = 10;
    static final int USERS = 4;
    static final Duration TTL = Duration.ofMinutes(8);
    static final Duration EXTRA = Duration.ofMinutes(4);

    private static final DefaultRedisScript<List> SNAPSHOT = new DefaultRedisScript<>(
            "local r = {} for s = 1, " + SEATS + " do "
                    + "r[#r+1] = redis.call('BITFIELD', KEYS[1], 'GET', 'u2', '#' .. s)[1] "
                    + "r[#r+1] = redis.call('GET', 'hold:{' .. ARGV[1] .. '}:' .. s) or '' end "
                    + "for u = 0, " + (USERS - 1) + " do r[#r+1] = redis.call('GET', 'uhold:{' .. ARGV[1] .. '}:' .. ARGV[2 + u]) or '' end "
                    + "return r", List.class);

    private static final class Hold {
        final String id; final int user; final Set<Integer> seats; long expires; boolean extended;
        Hold(String id, int user, Set<Integer> seats, long expires) { this.id = id; this.user = user; this.seats = seats; this.expires = expires; }
    }

    private final ReactiveStringRedisTemplate redis;
    private final ReservationEngine engine;
    private final MutableClock clock;
    private final long match;
    private final UUID[] users = new UUID[USERS];
    private final Map<String, Hold> holds = new HashMap<>();          // active holds
    private final Map<Integer, String> userHold = new HashMap<>();     // user -> hold id
    private final Map<Integer, String> seatOwner = new HashMap<>();    // seat -> hold id
    private final Map<String, String> idem = new HashMap<>();          // user/key -> "holdId|expires"
    private final List<String> everHeld = new ArrayList<>();

    public ModelChecker(ReactiveStringRedisTemplate redis, LuaScripts scripts, long match) {
        this.redis = redis;
        this.match = match;
        this.clock = new MutableClock(Instant.parse("2027-01-01T00:00:00Z"));
        this.engine = new ReservationEngine(redis,
                new ReservationProperties(TTL, 6, EXTRA, 500, null), clock, scripts, 104_123);
        for (int i = 0; i < USERS; i++) users[i] = UUID.randomUUID();
    }

    /** @return a description of the first disagreement, empty if Redis behaved like the model throughout. */
    public Optional<String> run(List<Op> ops) {
        for (int step = 0; step < ops.size(); step++) {
            Op op = ops.get(step);
            String problem = apply(op);
            if (problem == null) problem = compareState();
            if (problem != null) return Optional.of("step " + step + " " + op + ": " + problem);
        }
        return Optional.empty();
    }

    private String apply(Op op) {
        long now = clock.millis();
        switch (op) {
            case Op.Reserve r -> {
                String idemKey = r.idemKey() == null ? null : "k" + r.idemKey();
                String idemId = idemKey == null ? null : r.user() + "/" + idemKey;
                ReserveOutcome got = engine.reserve(match, users[r.user()], r.seats(), idemKey).block();
                if (idemId != null && idem.containsKey(idemId)) {
                    String[] p = idem.get(idemId).split("\\|");
                    return got.equals(new ReserveOutcome.Held(p[0], Instant.ofEpochMilli(Long.parseLong(p[1])), true)) ? null : "expected replay, got " + got;
                }
                if (r.seats().isEmpty() || r.seats().size() > 6 || new HashSet<>(r.seats()).size() != r.seats().size()) {
                    return got instanceof ReserveOutcome.Invalid ? null : "expected Invalid, got " + got;
                }
                String mine = userHold.get(r.user());
                List<Integer> refused = new ArrayList<>();
                for (int s : r.seats()) {
                    String owner = seatOwner.get(s);
                    if (owner != null && !owner.equals(mine)) refused.add(s);
                }
                if (!refused.isEmpty()) {
                    return got.equals(new ReserveOutcome.Conflict(refused)) ? null : "expected Conflict" + refused + ", got " + got;
                }
                if (!(got instanceof ReserveOutcome.Held h) || h.replayed()) return "expected Held, got " + got;
                if (mine != null) free(holds.get(mine));
                long expires = now + TTL.toMillis();
                if (!h.expiresAt().equals(Instant.ofEpochMilli(expires))) return "wrong expiry " + h.expiresAt();
                Hold hold = new Hold(h.holdId(), r.user(), new HashSet<>(r.seats()), expires);
                holds.put(hold.id, hold);
                userHold.put(r.user(), hold.id);
                hold.seats.forEach(s -> seatOwner.put(s, hold.id));
                everHeld.add(hold.id);
                if (idemId != null) idem.put(idemId, hold.id + "|" + expires);
                return null;
            }
            case Op.Release r -> {
                String id = pick(r.pick());
                long got = engine.release(match, users[r.user()], id).block();
                Hold h = holds.get(id);
                long expected = (h != null && id.equals(userHold.get(r.user()))) ? h.seats.size() : 0;
                if (expected > 0) free(h);
                return got == expected ? null : "release freed " + got + ", expected " + expected;
            }
            case Op.Extend e -> {
                String id = pick(e.pick());
                ExtendOutcome got = engine.extend(match, users[e.user()], id).block();
                Hold h = holds.get(id);
                ExtendOutcome expected;
                if (h == null || !id.equals(userHold.get(e.user())) || h.expires <= now) expected = new ExtendOutcome.NotFound();
                else if (h.extended) expected = new ExtendOutcome.AlreadyExtended();
                else { h.extended = true; h.expires += EXTRA.toMillis(); expected = new ExtendOutcome.Extended(Instant.ofEpochMilli(h.expires)); }
                return got.equals(expected) ? null : "extend gave " + got + ", expected " + expected;
            }
            case Op.Advance a -> clock.advance(Duration.ofSeconds(a.seconds()));
            case Op.Sweep s -> {
                long got = engine.sweep(match).block();
                long expected = 0;
                for (Hold h : new ArrayList<>(holds.values())) {
                    if (h.expires <= clock.millis()) { expected += h.seats.size(); free(h); }
                }
                return got == expected ? null : "sweep freed " + got + ", expected " + expected;
            }
        }
        return null;
    }

    private String pick(int pick) {
        return everHeld.isEmpty() ? UUID.randomUUID().toString() : everHeld.get(Math.floorMod(pick, everHeld.size()));
    }

    private void free(Hold h) {
        h.seats.forEach(s -> seatOwner.remove(s, h.id));
        holds.remove(h.id);
        if (h.id.equals(userHold.get(h.user))) userHold.remove(h.user);
    }

    private String compareState() {
        List<String> args = new ArrayList<>();
        args.add(Long.toString(match));
        for (UUID u : users) args.add(u.toString());
        List<?> snap = redis.execute(SNAPSHOT, List.of("state:{" + match + "}"), args).next().block();
        for (int s = 1; s <= SEATS; s++) {
            long state = Long.parseLong(snap.get((s - 1) * 2).toString());
            String key = snap.get((s - 1) * 2 + 1).toString();
            String owner = seatOwner.get(s);
            if ((owner != null ? 1 : 0) != state) return "seat " + s + " state " + state + " but model owner " + owner;
            if (owner != null && !owner.equals(key)) return "seat " + s + " hold key " + key + " but model owner " + owner;
        }
        for (int u = 0; u < USERS; u++) {
            String got = snap.get(SEATS * 2 + u).toString();
            String expected = userHold.getOrDefault(u, "");
            if (!got.equals(expected)) return "user " + u + " hold " + got + " but model " + expected;
        }
        Map<String, Integer> perHold = new TreeMap<>();
        seatOwner.values().forEach(id -> perHold.merge(id, 1, Integer::sum));
        if (perHold.values().stream().anyMatch(n -> n > 6)) return "a hold has more than 6 seats";
        return null;
    }
}
