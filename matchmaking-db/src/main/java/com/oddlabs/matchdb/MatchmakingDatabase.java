package com.oddlabs.matchdb;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/// Runs Flyway schema migrations for matchmaking databases.
public final class MatchmakingDatabase {
  private static final String MIGRATIONS_LOCATION = "classpath:db/migration";

  private MatchmakingDatabase() {}

  public static void migrate(DataSource dataSource) {
    Flyway.configure(MatchmakingDatabase.class.getClassLoader())
        .dataSource(dataSource)
        .locations(MIGRATIONS_LOCATION)
        .load()
        .migrate();
  }
}
