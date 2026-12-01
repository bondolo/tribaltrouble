package com.oddlabs.matchserver;

import com.oddlabs.matchdb.MatchmakingDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.sqlite.SQLiteDataSource;

/// Database connections and lifecycle for one matchmaking database.
@NullMarked
public final class DBUtils implements AutoCloseable {
  public static final String DEFAULT_SQLITE_URL = "jdbc:sqlite:file:oddlabs?mode=memory&cache=shared";

  private static final Logger logger = Logger.getLogger(DBUtils.class.getName());
  private final DataSource dataSource;
  private final @Nullable Connection keepAliveConnection;

  private DBUtils(DataSource dataSource, boolean keepAlive) {
    this.dataSource = dataSource;
    try {
      // Keep shared in-memory SQLite state alive for this instance.
      keepAliveConnection = keepAlive ? dataSource.getConnection() : null;
    } catch (SQLException e) {
      throw new RuntimeException("Failed to open SQLite in-memory keep-alive connection", e);
    }
    createDefaultSchema(dataSource);
  }

  public static DBUtils createInMemoryDatabase() {
    SQLiteDataSource sqliteDs = new SQLiteDataSource();
    sqliteDs.setUrl("jdbc:sqlite:file:oddlabs-" + UUID.randomUUID() + "?mode=memory&cache=shared");
    return new DBUtils(sqliteDs, true);
  }

  public static DBUtils connect(String address, @Nullable String user, @Nullable String password) {
    String dbUrl = System.getProperty("tribaltrouble.db.url", address);
    if (dbUrl.isEmpty()
        || dbUrl.contains(":memory:")
        || dbUrl.contains("mode=memory")
        || "memory".equalsIgnoreCase(System.getProperty("tribaltrouble.db.type"))) {
      return createInMemoryDatabase();
    }
    try {
      SQLiteDataSource sqliteDs = new SQLiteDataSource();
      sqliteDs.setUrl(dbUrl);
      try (Connection c = sqliteDs.getConnection()) {
        // Verify connection
      }
      return new DBUtils(sqliteDs, false);
    } catch (Exception e) {
      return createInMemoryDatabase();
    }
  }

  private static void createDefaultSchema(DataSource ds) {
    MatchmakingDatabase.migrate(ds);
  }

  public Connection createDatabaseConnection() throws SQLException {
    return dataSource.getConnection();
  }

  public PreparedStatement createStatement(String sql) throws SQLException {
    return createDatabaseConnection().prepareStatement(sql);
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
