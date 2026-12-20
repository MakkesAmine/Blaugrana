package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.db.Database;
import io.github.makkesamine.blaugrana.db.Seeder;
import io.github.makkesamine.blaugrana.stadium.StadiumSpec;
import java.util.UUID;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Redis, PostgreSQL (migrated and seeded) and Kafka, all real, started once for the whole test run. */
public abstract class FullInfraSupport extends RedisContainerSupport {

    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    // throw-away values made for the test run: they protect nothing
    protected static final String JWT_SECRET = "jwt-" + UUID.randomUUID() + UUID.randomUUID();
    protected static final String WEBHOOK_SECRET = "hook-" + UUID.randomUUID() + UUID.randomUUID();

    static {
        POSTGRES.start();
        KAFKA.start();
        try {
            PGSimpleDataSource ds = new PGSimpleDataSource();
            ds.setUrl(POSTGRES.getJdbcUrl());
            ds.setUser(POSTGRES.getUsername());
            ds.setPassword(POSTGRES.getPassword());
            Database.migrate(ds);
            String json = new String(StadiumSpec.class.getResourceAsStream("/camp-nou.json").readAllBytes());
            Seeder.seed(ds, StadiumSpec.loadDefault(), json);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void infraProperties(DynamicPropertyRegistry r) {
        r.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + POSTGRES.getDatabaseName());
        r.add("spring.r2dbc.username", POSTGRES::getUsername);
        r.add("spring.r2dbc.password", POSTGRES::getPassword);
        r.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        r.add("spring.flyway.user", POSTGRES::getUsername);
        r.add("spring.flyway.password", POSTGRES::getPassword);
        r.add("spring.data.redis.password", () -> "");
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("blaugrana.auth.jwt-secret", () -> JWT_SECRET);
        r.add("blaugrana.payment.webhook-secret", () -> WEBHOOK_SECRET);
        r.add("blaugrana.jobs.enabled", () -> "false");
        r.add("blaugrana.reservation.sweeper.enabled", () -> "false");
    }
}
