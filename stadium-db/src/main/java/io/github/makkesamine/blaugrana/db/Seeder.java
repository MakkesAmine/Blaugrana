package io.github.makkesamine.blaugrana.db;

import io.github.makkesamine.blaugrana.stadium.Seat;
import io.github.makkesamine.blaugrana.stadium.StadiumLayout;
import io.github.makkesamine.blaugrana.stadium.StadiumSpec;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/**
 * Fills an empty database: the venue, its zones, every seat, 20 synthetic matches and their prices.
 * Everything is deterministic (fixed dates, fixed names), so two runs give the same data.
 * Matches, opponents and prices are synthetic; prices are estimates, not official figures.
 */
public final class Seeder {

    static final short VENUE_ID = 1;
    /** Estimated base price (cents) of a seat in a standard match, per zone. Press-based order of magnitude. */
    static final Map<String, Integer> BASE_CENTS = Map.ofEntries(
            Map.entry("UPPER_GOAL", 14_600), Map.entry("UPPER_LATERAL", 17_500), Map.entry("UPPER_TRIBUNA", 19_000),
            Map.entry("MIDDLE_GOAL", 19_000), Map.entry("MIDDLE_LATERAL", 24_000), Map.entry("MIDDLE_TRIBUNA", 26_500),
            Map.entry("LOWER_GOAL", 25_000), Map.entry("LOWER_LATERAL", 31_000), Map.entry("LOWER_TRIBUNA", 34_700),
            Map.entry("PREMIUM_GOAL", 47_500), Map.entry("PREMIUM_LATERAL", 47_500), Map.entry("PREMIUM_TRIBUNA", 47_500));
    static final Map<String, Double> DEMAND_FACTOR = Map.of("STANDARD", 1.0, "BIG", 1.4, "CLASICO", 3.3);
    static final String[] OPPONENTS = {
        "Ebro CF", "Turia United", "Montseny FC", "Llobregat City", "Tramuntana FC", "Capital Royals",
        "Cadi Rovers", "Garraf Athletic", "Ter Valley", "Segre Wanderers", "Besos Town", "Cardener FC",
        "Foix Albion", "Gaia United", "Anoia City", "Baix Sport", "Maresme FC", "Penedes Rovers", "Delta Athletic", "Emporda FC"};
    static final Instant FIRST_KICKOFF = Instant.parse("2027-01-10T20:00:00Z");
    /** Tickets of every match of the season are on sale from this date. */
    static final Instant SALE_OPENS = Instant.parse("2026-12-01T09:00:00Z");

    private Seeder() {}

    public static void seed(DataSource dataSource, StadiumSpec spec, String specJson) throws SQLException {
        List<Seat> seats = StadiumLayout.generate(spec);
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                insertVenue(c, specJson);
                Map<String, Short> zoneIds = insertZones(c, seats);
                insertSeats(c, seats, zoneIds);
                insertMatchesAndPrices(c, zoneIds);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private static void insertVenue(Connection c, String specJson) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO venue (id, name, layout_params) VALUES (?, ?, ?::jsonb)")) {
            ps.setShort(1, VENUE_ID);
            ps.setString(2, "Spotify Camp Nou (estimated reconstruction)");
            ps.setString(3, specJson);
            ps.executeUpdate();
        }
    }

    private static Map<String, Short> insertZones(Connection c, List<Seat> seats) throws SQLException {
        Map<String, Short> ids = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO zone (id, venue_id, code, tier, side_group, premium) VALUES (?, ?, ?, ?, ?, ?)")) {
            short next = 1;
            for (Seat s : seats) {
                if (!ids.containsKey(s.zone())) {
                    ids.put(s.zone(), next);
                    ps.setShort(1, next++);
                    ps.setShort(2, VENUE_ID);
                    ps.setString(3, s.zone());
                    ps.setString(4, s.tier());
                    ps.setString(5, s.zone().substring(s.zone().indexOf('_') + 1));
                    ps.setBoolean(6, s.premium());
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
        return ids;
    }

    private static void insertSeats(Connection c, List<Seat> seats, Map<String, Short> zoneIds) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO seat (id, venue_id, zone_id, tier, side, sector, row_no, seat_no, accessible, premium, x, y, z, nx, ny)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            int pending = 0;
            for (Seat s : seats) {
                ps.setInt(1, s.index() + 1);
                ps.setShort(2, VENUE_ID);
                ps.setShort(3, zoneIds.get(s.zone()));
                ps.setString(4, s.tier());
                ps.setString(5, s.side());
                ps.setShort(6, (short) s.sector());
                ps.setShort(7, (short) s.row());
                ps.setShort(8, (short) s.number());
                ps.setBoolean(9, s.accessible());
                ps.setBoolean(10, s.premium());
                ps.setDouble(11, s.x());
                ps.setDouble(12, s.y());
                ps.setDouble(13, s.z());
                ps.setDouble(14, s.nx());
                ps.setDouble(15, s.ny());
                ps.addBatch();
                if (++pending == 5_000) {
                    ps.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                ps.executeBatch();
            }
        }
    }

    private static void insertMatchesAndPrices(Connection c, Map<String, Short> zoneIds) throws SQLException {
        List<Long> ids = new ArrayList<>();
        List<String> demand = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO match (venue_id, home, away, kickoff, sale_opens_at, demand_class, status)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'ON_SALE') RETURNING id")) {
            for (int i = 0; i < OPPONENTS.length; i++) {
                Instant kickoff = FIRST_KICKOFF.plus(7L * i, ChronoUnit.DAYS);
                String cls = i == 5 ? "CLASICO" : (i % 4 == 0 ? "BIG" : "STANDARD");
                ps.setShort(1, VENUE_ID);
                ps.setString(2, "Blaugrana");
                ps.setString(3, OPPONENTS[i]);
                ps.setTimestamp(4, Timestamp.from(kickoff));
                ps.setTimestamp(5, Timestamp.from(SALE_OPENS));
                ps.setString(6, cls);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    ids.add(rs.getLong(1));
                    demand.add(cls);
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO price (match_id, zone_id, amount_cents) VALUES (?, ?, ?)")) {
            for (int m = 0; m < ids.size(); m++) {
                double factor = DEMAND_FACTOR.get(demand.get(m));
                for (Map.Entry<String, Short> z : zoneIds.entrySet()) {
                    ps.setLong(1, ids.get(m));
                    ps.setShort(2, z.getValue());
                    ps.setInt(3, (int) (Math.round(BASE_CENTS.get(z.getKey()) * factor / 100.0) * 100));
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
    }
}
