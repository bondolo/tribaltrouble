package com.oddlabs.matchserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.util.PasswordHasher;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Tests for database schema creation, user registration, and query operations.
@NullMarked
final class DBInterfaceTest {
  private final DBUtils dbUtils;
  private final DBInterface database;

  DBInterfaceTest() throws SQLException {
    this.dbUtils = DBUtils.createInMemoryDatabase();
    this.database = new DBInterface(dbUtils);
  }

  @AfterEach
  void closeDatabase() {
    dbUtils.close();
  }

  @Test
  void defaultSchemaCreated() throws SQLException {
    try (Connection conn = dbUtils.createDatabaseConnection();
        Statement stmt = conn.createStatement()) {
      try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM registrations")) {
        assertTrue(rs.next());
      }
      try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM profiles")) {
        assertTrue(rs.next());
      }
      try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM settings")) {
        assertTrue(rs.next());
      }
      try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM messages")) {
        assertTrue(rs.next());
      }
    }
    assertEquals("1116", database.getSetting("revision"));
    assertEquals("5", database.getSetting("max_profiles"));
  }

  @Test
  void databaseInstancesDoNotShareState() throws Exception {
    database.createUser(new Login("isolated", "secret123"), new LoginDetails("isolated@example.com"), null);

    try (DBUtils otherDbUtils = DBUtils.createInMemoryDatabase()) {
      DBInterface otherDatabase = new DBInterface(otherDbUtils);

      assertTrue(database.usernameExists("isolated"));
      assertFalse(otherDatabase.usernameExists("isolated"));
      otherDatabase.createUser(new Login("isolated", "other-secret"), new LoginDetails("other@example.com"), null);
      assertTrue(otherDatabase.usernameExists("isolated"));
    }
  }

  @Test
  void createUserDirectInsertion() throws Exception {
    Login login = new Login("alice", "secret123");
    LoginDetails details = new LoginDetails("alice@example.com");

    database.createUser(login, details, null);

    assertTrue(database.usernameExists("alice"));
    assertTrue(database.queryUser("alice", "secret123"));
    assertFalse(database.queryUser("alice", "wrongpassword"));

    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT reg_key, email, password FROM registrations WHERE username = ?")) {
      stmt.setString(1, "alice");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertNull(rs.getString("reg_key"));
        assertEquals("alice@example.com", rs.getString("email"));
        String storedHash = rs.getString("password");
        assertNotNull(storedHash);
        assertTrue(storedHash.startsWith("$pbkdf2-sha256$"));
        assertFalse("secret123".equals(storedHash));
        assertTrue(PasswordHasher.verify("secret123", storedHash));
        assertFalse(PasswordHasher.verify("wrongpassword", storedHash));
      }
    }
  }

  @Test
  void queryUserRejectsLegacyUnsaltedSha1Hash() throws Exception {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO registrations (username, email, password) VALUES (?, ?, ?)")) {
      stmt.setString(1, "legacy_sha1_user");
      stmt.setString(2, "legacy@example.com");
      stmt.setString(3, "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3");
      stmt.executeUpdate();
    }

    assertTrue(database.usernameExists("legacy_sha1_user"));
    assertFalse(database.queryUser("legacy_sha1_user", "test"));
  }

  @Test
  void duplicateUsernameThrowsException() throws Exception {
    Login login1 = new Login("bob", "password123");
    LoginDetails details1 = new LoginDetails("bob@example.com");
    database.createUser(login1, details1, null);

    Login login2 = new Login("bob", "differentpassword");
    LoginDetails details2 = new LoginDetails("bob2@example.com");
    assertThrows(SQLException.class, () -> database.createUser(login2, details2, null));
  }

  @Test
  void sqliteUsernameUniqueConstraintReportsItsActualDriverMetadata() throws Exception {
    database.createUser(new Login("constraint_user", "password123"), new LoginDetails("constraint@example.com"), null);
    SQLException failure;
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO registrations (username, email, password) VALUES (?, ?, ?)")) {
      stmt.setString(1, "constraint_user");
      stmt.setString(2, "duplicate@example.com");
      stmt.setString(3, "unused");
      failure = assertThrows(SQLException.class, stmt::executeUpdate);
    }

    assertEquals(19, failure.getErrorCode());
    assertTrue(failure.getMessage().contains("registrations.username"));
    assertTrue(DBInterface.isUsernameUniqueViolation(failure));
  }

  @Test
  void usernameExistsCaseInsensitive() throws Exception {
    Login login = new Login("charlie", "password123");
    LoginDetails details = new LoginDetails("charlie@example.com");
    database.createUser(login, details, null);

    assertTrue(database.usernameExists("charlie"));
    assertTrue(database.usernameExists("CHARLIE"));
    assertTrue(database.usernameExists("Charlie"));
    assertFalse(database.usernameExists("nonexistentuser"));
  }

  @Test
  void profileCreationAndLookup() throws Exception {
    Login login = new Login("david", "password123");
    LoginDetails details = new LoginDetails("david@example.com");
    database.createUser(login, details, null);

    database.createProfile("david", "DaveHero");
    assertTrue(database.nickExists("DaveHero"));
    assertFalse(database.nickExists("UnknownHero"));

    Profile[] profiles = database.getProfiles("david", 1116);
    assertEquals(1, profiles.length);
    assertEquals("DaveHero", profiles[0].nick());

    Profile profile = database.getProfile("david", "DaveHero", 1116);
    assertNotNull(profile);
    assertEquals("DaveHero", profile.nick());
    assertEquals(1000, profile.rating());
  }

  @Test
  void createGameReturnsIdOfInsertedGame() throws SQLException {
    Game game =
        new Game(
            "Test Game",
            MapSize.MEDIUM,
            Terrain.NATIVE,
            (byte) 5,
            (byte) 5,
            (byte) 5,
            false,
            GameSpeed.NORMAL,
            "MM-CODE",
            0.5f,
            250);

    int firstGameId = database.createGame(game, "Host");
    int secondGameId = database.createGame(game, "Host");

    assertTrue(firstGameId > 0);
    assertTrue(secondGameId > firstGameId);
  }

  @Test
  void databaseErrorsPropagateInsteadOfLookingLikeMissingData() throws SQLException {
    assertNull(database.getWins("Unknown"));

    try (Connection conn = dbUtils.createDatabaseConnection();
        Statement stmt = conn.createStatement()) {
      stmt.execute("DROP TABLE profiles");
      stmt.execute("DROP TABLE games");
      stmt.execute("DROP TABLE online_profiles");
    }

    assertThrows(SQLException.class, () -> database.getProfile("unknown", "Unknown", 1116));
    assertThrows(SQLException.class, () -> database.getWins("Unknown"));
    assertThrows(SQLException.class, () -> database.getTopRankings(50));
    assertThrows(SQLException.class, () -> database.increaseWins("Unknown"));
    assertThrows(SQLException.class, () -> database.profileOnline("Unknown"));

    Game game =
        new Game(
            "Test Game",
            MapSize.MEDIUM,
            Terrain.NATIVE,
            (byte) 5,
            (byte) 5,
            (byte) 5,
            false,
            GameSpeed.NORMAL,
            "MM-CODE",
            0.5f,
            250);
    assertThrows(SQLException.class, () -> database.createGame(game, "Host"));
  }

  @Test
  void profileLifecycleAndStats() throws Exception {
    Login login = new Login("eve", "password123");
    LoginDetails details = new LoginDetails("eve@example.com");
    database.createUser(login, details, null);

    database.createProfile("eve", "EveChamp");
    database.setLastUsedProfile("eve", "EveChamp");
    assertEquals("EveChamp", database.getLastUsedProfile("eve"));

    assertEquals(0, database.getWins("EveChamp"));
    database.increaseWins("EveChamp");
    assertEquals(1, database.getWins("EveChamp"));

    assertEquals(1000, database.getRating("EveChamp"));
    database.updateRating("EveChamp", 25);
    assertEquals(1025, database.getRating("EveChamp"));

    database.deleteProfile("eve", "EveChamp");
    assertFalse(database.nickExists("EveChamp"));
    assertNull(database.getProfile("eve", "EveChamp", 1116));
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT rating, wins, losses FROM deleted_profiles WHERE nick = ?")) {
      stmt.setString(1, "EveChamp");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(1025, rs.getInt("rating"));
        assertEquals(1, rs.getInt("wins"));
        assertEquals(0, rs.getInt("losses"));
      }
    }
  }

  @Test
  void deleteProfileLeavesProfileWhenArchivalFails() throws Exception {
    database.createUser(new Login("frank", "password123"), new LoginDetails("frank@example.com"), null);
    database.createProfile("frank", "FrankHero");

    try (Connection conn = dbUtils.createDatabaseConnection();
        Statement stmt = conn.createStatement()) {
      stmt.execute(
          "CREATE TRIGGER reject_profile_archive BEFORE INSERT ON deleted_profiles "
              + "BEGIN SELECT RAISE(ABORT, 'archive rejected'); END");
    }

    assertThrows(SQLException.class, () -> database.deleteProfile("frank", "FrankHero"));

    assertTrue(database.nickExists("FrankHero"));
    assertNotNull(database.getProfile("frank", "FrankHero", 1116));
  }

  @Test
  void unrelatedUniqueConstraintIsNotClassifiedAsUsernameConflict() throws Exception {
    database.createUser(new Login("competing", "password123"), new LoginDetails("shared@example.com"), null);
    try (Connection conn = dbUtils.createDatabaseConnection();
        Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE UNIQUE INDEX registrations_email_unique ON registrations (email)");
    }

    SQLException failure =
        assertThrows(
            SQLException.class,
            () ->
                database.createUserIfAbsent(
                    new Login("different-user", "password123"), new LoginDetails("shared@example.com"), null));

    assertFalse(DBInterface.isUsernameUniqueViolation(failure));
    assertTrue(database.usernameExists("competing"));
  }

  @Test
  void concurrentCaseInsensitiveRegistrationCreatesOnlyOneAccount(@TempDir Path directory) throws Exception {
    try (DBUtils concurrentDbUtils = DBUtils.connect("jdbc:sqlite:" + directory.resolve("race.db"), null, null)) {
      DBInterface concurrentDatabase = new DBInterface(concurrentDbUtils);
      CountDownLatch start = new CountDownLatch(1);
      AtomicReference<Boolean> firstResult = new AtomicReference<>();
      AtomicReference<Boolean> secondResult = new AtomicReference<>();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      Thread first =
          Thread.startVirtualThread(() ->
              createUserAfterStart(start, concurrentDatabase, "Racer", "first@example.com", firstResult, failure));
      Thread second =
          Thread.startVirtualThread(() ->
              createUserAfterStart(start, concurrentDatabase, "racer", "second@example.com", secondResult, failure));
      start.countDown();
      first.join(15_000);
      second.join(15_000);

      assertFalse(first.isAlive());
      assertFalse(second.isAlive());
      assertNull(failure.get());
      assertEquals(1, (firstResult.get() ? 1 : 0) + (secondResult.get() ? 1 : 0));
      assertTrue(concurrentDatabase.usernameExists("RACER"));
    }
  }

  private static void createUserAfterStart(
      CountDownLatch start,
      DBInterface database,
      String username,
      String email,
      AtomicReference<Boolean> result,
      AtomicReference<Throwable> failure) {
    try {
      start.await();
      result.set(database.createUserIfAbsent(new Login(username, "password123"), new LoginDetails(email), null));
    } catch (Throwable e) {
      failure.compareAndSet(null, e);
    }
  }

  @Test
  void onlineProfileTracking() throws SQLException {
    database.profileOnline("ActivePlayer");
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT count(*) FROM online_profiles WHERE nick = ?")) {
      stmt.setString(1, "ActivePlayer");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(1, rs.getInt(1));
      }
    }

    database.profileOffline("ActivePlayer");
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT count(*) FROM online_profiles WHERE nick = ?")) {
      stmt.setString(1, "ActivePlayer");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1));
      }
    }
  }

  @Test
  void serverSettingsVerification() throws SQLException {
    assertEquals(2, database.getSettingsInt("min_username_length"));
    assertEquals(20, database.getSettingsInt("max_username_length"));
    assertEquals(6, database.getSettingsInt("min_password_length"));
    assertEquals(20, database.getSettingsInt("max_password_length"));
    assertEquals(5, database.getSettingsInt("max_profiles"));
    assertEquals(1116, database.getSettingsInt("revision"));
    assertTrue(database.getSetting("allowed_chars").contains(";"));
    assertThrows(SQLException.class, () -> database.getSetting("nonexistent_setting"));
  }

  @Test
  void postSystemMessage() throws SQLException {
    String msg = "System smoke test message";
    dbUtils.postSystemMessage(msg);

    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT message FROM messages WHERE message = ?")) {
      stmt.setString(1, msg);
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(msg, rs.getString("message"));
      }
    }
  }
}
