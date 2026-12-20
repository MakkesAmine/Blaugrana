package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.db.Seeder;
import io.github.makkesamine.blaugrana.stadium.StadiumSpec;
import java.sql.Connection;
import java.sql.ResultSet;
import org.postgresql.ds.PGSimpleDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Fills an empty database with the stadium, 20 synthetic matches and their prices, once.
 * Off by default: switch it on for the first run with BLAUGRANA_SEED=true.
 */
@Component
class SeedOnStartup {

    private static final Logger log = LoggerFactory.getLogger(SeedOnStartup.class);

    private final boolean enabled;
    private final String url;
    private final String user;
    private final String password;

    SeedOnStartup(@Value("${blaugrana.seed.enabled:false}") boolean enabled, @Value("${spring.flyway.url}") String url,
            @Value("${spring.flyway.user}") String user, @Value("${spring.flyway.password}") String password) {
        this.enabled = enabled;
        this.url = url;
        this.user = user;
        this.password = password;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    void seedIfEmpty() throws Exception {
        if (!enabled) return;
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(url + (url.contains("?") ? "&" : "?") + "reWriteBatchedInserts=true");
        ds.setUser(user);
        ds.setPassword(password);
        try (Connection c = ds.getConnection(); ResultSet rs = c.createStatement().executeQuery("SELECT count(*) FROM venue")) {
            rs.next();
            if (rs.getLong(1) > 0) {
                log.info("seed: the database already has a venue, nothing to do");
                return;
            }
        }
        String json = new String(StadiumSpec.class.getResourceAsStream("/camp-nou.json").readAllBytes());
        long t0 = System.currentTimeMillis();
        Seeder.seed(ds, StadiumSpec.loadDefault(), json);
        log.info("seed: stadium, matches and prices created in {} ms", System.currentTimeMillis() - t0);
    }
}
