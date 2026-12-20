package io.github.makkesamine.blaugrana.ticket;

import io.github.makkesamine.blaugrana.common.QrToken;
import io.github.makkesamine.blaugrana.db.Database;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real PostgreSQL (migrated) and Kafka; a signing key made for the test run. */
public abstract class WorkerInfra {

    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    protected static final KeyPair QR_KEYS;

    static {
        try {
            QR_KEYS = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            POSTGRES.start();
            KAFKA.start();
            PGSimpleDataSource ds = new PGSimpleDataSource();
            ds.setUrl(POSTGRES.getJdbcUrl());
            ds.setUser(POSTGRES.getUsername());
            ds.setPassword(POSTGRES.getPassword());
            Database.migrate(ds);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("ticket-worker.qr-private-key", () -> Base64.getEncoder().encodeToString(QR_KEYS.getPrivate().getEncoded()));
    }
}
