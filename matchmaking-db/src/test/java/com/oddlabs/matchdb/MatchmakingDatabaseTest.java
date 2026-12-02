package com.oddlabs.matchdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;

/// Tests for Flyway matchmaking database migration initialization.
@NullMarked
final class MatchmakingDatabaseTest {

  @Test
  void usernameConstraintClassificationRequiresSpecificColumn() {
    SQLException usernameViolation = new SQLException("UNIQUE constraint failed: registrations.username", null, 2067);
    SQLException emailViolation = new SQLException("UNIQUE constraint failed: registrations.email", null, 2067);
    SQLException genericViolation = new SQLException("UNIQUE constraint failed", null, 19);

    assertTrue(RegistrationConstraints.isUsernameUniqueViolation(usernameViolation));
    assertFalse(RegistrationConstraints.isUsernameUniqueViolation(emailViolation));
    assertFalse(RegistrationConstraints.isUsernameUniqueViolation(genericViolation));
  }

  @Test
  void migrateCreatesTablesAndDefaultSettingsIdempotently() throws SQLException {
    SQLiteDataSource dataSource = new SQLiteDataSource();
    dataSource.setUrl("jdbc:sqlite:file:matchdb_flyway_test?mode=memory&cache=shared");

    try (Connection keepAlive = dataSource.getConnection()) {
      MatchmakingDatabase.migrate(dataSource);
      MatchmakingDatabase.migrate(dataSource);

      List<String> expectedTables =
          List.of(
              "registrations",
              "profiles",
              "deleted_profiles",
              "settings",
              "games",
              "game_reports",
              "connections",
              "online_profiles",
              "messages");
      try (Statement stmt = keepAlive.createStatement()) {
        for (String table : expectedTables) {
          try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM " + table)) {
            assertTrue(rs.next());
          }
        }
        try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM settings")) {
          assertTrue(rs.next());
          assertEquals(7, rs.getInt(1));
        }
      }

      assertSetting(keepAlive, "max_profiles", "5");
      assertSetting(keepAlive, "min_username_length", "2");
      assertSetting(keepAlive, "max_username_length", "20");
      assertSetting(keepAlive, "min_password_length", "6");
      assertSetting(keepAlive, "max_password_length", "20");
      assertSetting(keepAlive, "revision", "1116");
    }
  }

  private static void assertSetting(Connection connection, String property, String expectedValue) throws SQLException {
    try (PreparedStatement stmt = connection.prepareStatement("SELECT value FROM settings WHERE property = ?")) {
      stmt.setString(1, property);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(expectedValue, rs.getString(1));
      }
    }
  }
}
