package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchserver.DBInterface;
import com.oddlabs.matchserver.DBUtils;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/// Shared database setup, polling, and fixture helpers for matchmaking integration tests.
final class MatchmakingIntegrationSupport {
  private static final long IO_TIMEOUT_NANOS = 5_000_000_000L;

  private MatchmakingIntegrationSupport() {}

  static void setUpMatchmakingDatabase(DBUtils dbUtils, DBInterface database) throws SQLException {
    database.initDropGames();
    database.clearOnlineProfiles();
    try (Connection connection = dbUtils.createDatabaseConnection();
        PreparedStatement statement = connection.prepareStatement("UPDATE settings SET value = ? WHERE property = ?")) {
      statement.setString(1, Integer.toString(AppConfig.REVISION));
      statement.setString(2, "revision");
      statement.executeUpdate();
    }
  }

  static void tickUntil(NetworkSelector selector, BooleanSupplier condition) throws IOException, InterruptedException {
    long deadline = System.nanoTime() + IO_TIMEOUT_NANOS;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      selector.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for matchmaking client/server condition");
  }

  static Game createGame(String name) {
    return new Game(
        name,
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
  }

  static void createActiveProfile(
      NetworkSelector selector,
      MatchmakingClient client,
      String username,
      String password,
      String email,
      String nickname)
      throws IOException, InterruptedException {
    client.login(selector, new Login(username, password), new LoginDetails(email));
    tickUntil(selector, client::isConnected);

    RecordingProfileListener profileListener = new RecordingProfileListener();
    client.setCreatingProfileListener(profileListener);
    client.createProfile(nickname);
    tickUntil(selector, () -> profileListener.created || profileListener.error != null);
    assertTrue(profileListener.created);
    assertNull(profileListener.error);

    client.setProfile(nickname);
    tickUntil(selector, () -> client.getProfile() != null);
  }

  static final class RecordingProfileListener implements ProfileListener {
    boolean created;
    @Nullable MatchmakingError error;

    @Override
    public void success() {
      created = true;
    }

    @Override
    public void error(MatchmakingError error) {
      this.error = error;
    }
  }
}
