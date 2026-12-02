package com.oddlabs.matchserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/// Tests database mode selection and startup failure behavior.
@NullMarked
final class DBUtilsTest {
  @Test
  void invalidPersistentDatabaseFailsInsteadOfFallingBack() {
    String invalidUrl = "jdbc:unsupported:database";

    IllegalStateException exception =
        assertThrows(IllegalStateException.class, () -> DBUtils.connect(invalidUrl, null, null));

    assertTrue(exception.getMessage().contains(invalidUrl));
    assertNotNull(exception.getCause());
  }

  @Test
  void emptyDatabaseUrlIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> DBUtils.connect("", null, null));
  }

  @Test
  void explicitInMemoryDatabaseInitializes() throws SQLException {
    try (DBUtils database = DBUtils.connect("jdbc:sqlite::memory:", null, null);
        Connection connection = database.createDatabaseConnection();
        PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM settings");
        ResultSet result = statement.executeQuery()) {
      assertTrue(result.next());
    }
  }

  @Test
  void recognizesInMemoryUrlFormsAndSystemProperty() {
    assertTrue(DBUtils.isMemoryDatabaseUrl("jdbc:sqlite::memory:"));
    assertTrue(DBUtils.isMemoryDatabaseUrl("jdbc:sqlite:file:database?mode=memory&cache=shared"));

    String previousValue = System.getProperty("tribaltrouble.db.type");
    try {
      System.setProperty("tribaltrouble.db.type", "memory");
      assertTrue(DBUtils.isMemoryDatabaseUrl("jdbc:sqlite:database.db"));
    } finally {
      if (previousValue == null) {
        System.clearProperty("tribaltrouble.db.type");
      } else {
        System.setProperty("tribaltrouble.db.type", previousValue);
      }
    }
  }

  @Test
  void fileDatabaseUsesWalAndBusyTimeout(@TempDir Path directory) throws SQLException {
    try (DBUtils database = DBUtils.connect("jdbc:sqlite:" + directory.resolve("matchmaking.db"), null, null);
        Connection connection = database.createDatabaseConnection();
        PreparedStatement journalModeStatement = connection.prepareStatement("PRAGMA journal_mode");
        ResultSet journalMode = journalModeStatement.executeQuery()) {
      assertTrue(journalMode.next());
      assertEquals("wal", journalMode.getString(1));
    }
    try (DBUtils database = DBUtils.connect("jdbc:sqlite:" + directory.resolve("timeout.db"), null, null);
        Connection connection = database.createDatabaseConnection();
        PreparedStatement timeoutStatement = connection.prepareStatement("PRAGMA busy_timeout");
        ResultSet timeout = timeoutStatement.executeQuery()) {
      assertTrue(timeout.next());
      assertEquals(5_000, timeout.getInt(1));
    }
  }

  @Test
  void fileDataSourceFactoryEnablesWalAndFallbackConfigurationKeepsBusyTimeout(@TempDir Path directory)
      throws SQLException {
    SQLiteDataSource walDataSource = DBUtils.createFileDataSource(directory.resolve("wal.db"));
    try (Connection connection = walDataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet journalMode = statement.executeQuery("PRAGMA journal_mode")) {
      assertTrue(journalMode.next());
      assertEquals("wal", journalMode.getString(1));
    }

    SQLiteDataSource fallbackDataSource =
        DBUtils.createSQLiteDataSource("jdbc:sqlite:" + directory.resolve("fallback.db"), false);
    try (Connection connection = fallbackDataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet busyTimeout = statement.executeQuery("PRAGMA busy_timeout")) {
      assertTrue(busyTimeout.next());
      assertEquals(5_000, busyTimeout.getInt(1));
    }
  }

  @Test
  void failedWalInitializationFallsBackAndRetainsBusyTimeout(@TempDir Path directory) throws SQLException {
    List<Boolean> walAttempts = new ArrayList<>();
    SQLiteDataSource dataSource =
        DBUtils.initializeFileDataSource(
            "jdbc:sqlite:" + directory.resolve("fallback.db"),
            (dbUrl, enableWal) -> {
              walAttempts.add(enableWal);
              return DBUtils.createSQLiteDataSource(dbUrl, false);
            });

    assertEquals(List.of(true, false), walAttempts);
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet busyTimeout = statement.executeQuery("PRAGMA busy_timeout")) {
      assertTrue(busyTimeout.next());
      assertEquals(5_000, busyTimeout.getInt(1));
    }
  }
}
