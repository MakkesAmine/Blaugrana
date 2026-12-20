package io.github.makkesamine.blaugrana.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.makkesamine.blaugrana.stadium.StadiumLayout;
import io.github.makkesamine.blaugrana.stadium.StadiumSpec;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.ResultSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class SchemaAndSeedTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static PGSimpleDataSource ds;
    static long seedMillis;

    @BeforeAll
    static void setUp() throws Exception {
        ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl() + "&reWriteBatchedInserts=true".replaceFirst("^&", POSTGRES.getJdbcUrl().contains("?") ? "&" : "?"));
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        Database.migrate(ds);
        StadiumSpec spec = StadiumSpec.loadDefault();
        String json = new String(StadiumSpec.class.getResourceAsStream("/camp-nou.json").readAllBytes());
        long t0 = System.nanoTime();
        Seeder.seed(ds, spec, json);
        seedMillis = (System.nanoTime() - t0) / 1_000_000;
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void seedFillsTheWholeStadiumInUnderTwoMinutes() throws Exception {
        assertThat(count("SELECT count(*) FROM seat")).isEqualTo(StadiumLayout.generate(StadiumSpec.loadDefault()).size());
        assertThat(count("SELECT count(*) FROM zone")).isEqualTo(12);
        assertThat(count("SELECT count(*) FROM match")).isEqualTo(20);
        assertThat(count("SELECT count(*) FROM price")).isEqualTo(20 * 12);
        assertThat(seedMillis).as("seed duration in ms").isLessThan(120_000);
        System.out.println("SEED_MILLIS=" + seedMillis);
    }

    @Test
    void seedIsRejectedOnANonEmptyDatabase() {
        StadiumSpec spec = StadiumSpec.loadDefault();
        assertThatThrownBy(() -> Seeder.seed(ds, spec, "{}")).isInstanceOf(SQLException.class);
    }

    @Test
    void theSameSeatCannotBeSoldTwiceForTheSameMatch() throws Exception {
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            st.execute("INSERT INTO app_user (id, email, password_hash) VALUES ('00000000-0000-0000-0000-000000000001', 'a@example.com', 'x')");
            for (int i = 1; i <= 2; i++) {
                st.execute("INSERT INTO orders (id, match_id, user_id, status, total_cents, idempotency_key) VALUES ('"
                        + UUID.nameUUIDFromBytes(("o" + i).getBytes()) + "', 1, '00000000-0000-0000-0000-000000000001', 'PAID', 100, 'k" + i + "')");
            }
            st.execute("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (1, 1, '"
                    + UUID.nameUUIDFromBytes("o1".getBytes()) + "', 'n1')");
            assertThatThrownBy(() -> st.execute("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (1, 1, '"
                    + UUID.nameUUIDFromBytes("o2".getBytes()) + "', 'n2')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ticket_one_per_seat_and_match");
            // the same seat for another match is fine
            st.execute("INSERT INTO ticket (match_id, seat_id, order_id, qr_nonce) VALUES (2, 1, '"
                    + UUID.nameUUIDFromBytes("o2".getBytes()) + "', 'n3')");
        }
    }

    @Test
    void anOrderKeyIsUniquePerRequestSoReplaysAreIdempotent() throws Exception {
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            st.execute("INSERT INTO app_user (id, email, password_hash) VALUES ('00000000-0000-0000-0000-000000000002', 'b@example.com', 'x') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO orders (match_id, user_id, status, total_cents, idempotency_key) VALUES (1, '00000000-0000-0000-0000-000000000002', 'CREATED', 10, 'same-key')");
            assertThatThrownBy(() -> st.execute("INSERT INTO orders (match_id, user_id, status, total_cents, idempotency_key) VALUES (1, '00000000-0000-0000-0000-000000000002', 'CREATED', 10, 'same-key')"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void invalidStatusesAreRefusedByTheDatabase() throws Exception {
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("UPDATE match SET status = 'WHATEVER' WHERE id = 1")).isInstanceOf(SQLException.class);
        }
    }
}
