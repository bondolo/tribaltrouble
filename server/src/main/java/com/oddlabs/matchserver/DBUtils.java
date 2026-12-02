package com.oddlabs.matchserver;

import com.oddlabs.matchdb.MatchmakingDatabase;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/// Database connections and lifecycle for one matchmaking database.
@NullMarked
public final class DBUtils implements AutoCloseable {
  public static final String DEFAULT_SQLITE_URL = "jdbc:sqlite:file:oddlabs?mode=memory&cache=shared";

  private static final int BUSY_TIMEOUT_MILLIS = 5_000;
  private static final Logger logger = Logger.getLogger(DBUtils.class.getName());
  private final DataSource dataSource;
  private final @Nullable Connection keepAliveConnection;

  private DBUtils(DataSource dataSource, boolean keepAlive) throws SQLException {
    this.dataSource = dataSource;
    // Keep shared in-memory SQLite state alive for this instance.
    keepAliveConnection = keepAlive ? dataSource.getConnection() : null;
    try {
      createDefaultSchema(dataSource);
    } catch (RuntimeException e) {
      close();
      throw e;
    }
  }

  public static DBUtils createInMemoryDatabase() throws SQLException {
    SQLiteDataSource sqliteDs =
        createSQLiteDataSource("jdbc:sqlite:file:oddlabs-" + UUID.randomUUID() + "?mode=memory&cache=shared", false);
    return new DBUtils(sqliteDs, true);
  }

  public static DBUtils connect(String address, @Nullable String user, @Nullable String password) throws SQLException {
    String dbUrl = System.getProperty("tribaltrouble.db.url", address);
    if (isMemoryDatabaseUrl(dbUrl)) {
      return createInMemoryDatabase();
    }
    if (dbUrl.isBlank()) {
      throw new IllegalArgumentException("Matchmaking database URL must not be blank");
    }

    SQLiteDataSource sqliteDs = initializeFileDataSource(dbUrl);
    try {
      return new DBUtils(sqliteDs, false);
    } catch (RuntimeException e) {
      throw new IllegalStateException("Failed to initialize matchmaking database at " + dbUrl, e);
    }
  }

  /// Creates a configured SQLite datasource for a URL and journal-mode policy.
  @FunctionalInterface
  interface SQLiteDataSourceFactory {
    SQLiteDataSource create(String dbUrl, boolean enableWal);
  }

  static SQLiteDataSource initializeFileDataSource(String dbUrl) throws SQLException {
    return initializeFileDataSource(dbUrl, DBUtils::createSQLiteDataSource);
  }

  static SQLiteDataSource initializeFileDataSource(String dbUrl, SQLiteDataSourceFactory dataSourceFactory)
      throws SQLException {
    SQLiteDataSource sqliteDs = dataSourceFactory.create(dbUrl, true);
    try (Connection connection = sqliteDs.getConnection();
        Statement statement = connection.createStatement();
        ResultSet journalMode = statement.executeQuery("PRAGMA journal_mode")) {
      if (!journalMode.next() || !"wal".equalsIgnoreCase(journalMode.getString(1))) {
        throw new SQLException("SQLite did not enable WAL mode");
      }
    } catch (SQLException | RuntimeException e) {
      logger.log(Level.WARNING, "Could not initialize SQLite WAL; retrying with the default journal mode", e);
      sqliteDs = dataSourceFactory.create(dbUrl, false);
    }
    return sqliteDs;
  }

  static boolean isMemoryDatabaseUrl(String dbUrl) {
    return dbUrl.contains(":memory:")
        || dbUrl.contains("mode=memory")
        || "memory".equalsIgnoreCase(System.getProperty("tribaltrouble.db.type"));
  }

  static SQLiteDataSource createSQLiteDataSource(String dbUrl, boolean enableWal) {
    SQLiteConfig config = new SQLiteConfig();
    config.setBusyTimeout(BUSY_TIMEOUT_MILLIS);
    if (enableWal) {
      config.setJournalMode(SQLiteConfig.JournalMode.WAL);
      config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
    }
    SQLiteDataSource sqliteDs = new SQLiteDataSource(config);
    sqliteDs.setUrl(dbUrl);
    return sqliteDs;
  }

  static SQLiteDataSource createFileDataSource(Path file) {
    return createSQLiteDataSource("jdbc:sqlite:" + file, true);
  }

  private static void createDefaultSchema(DataSource ds) {
    MatchmakingDatabase.migrate(ds);
  }

  public Connection createDatabaseConnection() throws SQLException {
    return dataSource.getConnection();
  }

  public void postSystemMessage(String message) throws SQLException {
    try (Connection conn = createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO messages (time, message) VALUES (CURRENT_TIMESTAMP, ?)")) {
      stmt.setString(1, message);
      stmt.executeUpdate();
    }
  }

  @Override
  public void close() {
    if (keepAliveConnection != null) {
      try {
        keepAliveConnection.close();
      } catch (SQLException e) {
        logger.finer(() -> "Keep-alive connection close exception: " + e);
      }
    }
  }
}
