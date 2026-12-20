package io.github.makkesamine.blaugrana.db;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/** Applies the schema migrations. */
public final class Database {

    private Database() {}

    public static void migrate(DataSource dataSource) {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    }
}
