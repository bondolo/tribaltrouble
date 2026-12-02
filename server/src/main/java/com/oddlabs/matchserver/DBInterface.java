package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.util.PasswordHasher;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Database queries and persistence operations for matchmaking services.
public final class DBInterface {
  private final DBUtils dbUtils;

  public DBInterface(DBUtils dbUtils) {
    this.dbUtils = dbUtils;
  }

  public boolean usernameExists(String username) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT username FROM registrations R WHERE lower(R.username) = lower(?)")) {
      stmt.setString(1, username);
      try (ResultSet result = stmt.executeQuery()) {
        boolean user_exists = result.next();
        return user_exists;
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public void createUser(Login login, LoginDetails login_details, @Nullable String reg_key) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO registrations (username, email, password) VALUES (?, ?, ?)")) {
      stmt.setString(1, login.username());
      stmt.setString(2, login_details.email());
      stmt.setString(3, PasswordHasher.hash(login.passwordDigest()));
      int row_count = stmt.executeUpdate();
      assert row_count == 1;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createUser", e);
      throw new RuntimeException(e);
    }
  }

  public boolean queryUser(String username, String password) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT password FROM registrations R WHERE lower(R.username) = lower(?) AND NOT R.disabled AND NOT R.banned")) {
      stmt.setString(1, username);
      try (ResultSet result = stmt.executeQuery()) {
        if (!result.next()) {
          PasswordHasher.dummyVerify(password);
          return false;
        }
        return PasswordHasher.verify(password, result.getString("password"));
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public Profile[] getProfiles(String username, int revision) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT nick, rating, wins, losses, invalid FROM profiles P, registrations R WHERE P.reg_id = R.id AND R.username = ?")) {
      stmt.setString(1, username);
      try (ResultSet result = stmt.executeQuery()) {
        List<Profile> profiles = new ArrayList<>();
        int index = 1;
        while (result.next()) {
          String nick = result.getString("nick").trim();
          int rating = result.getInt("rating");
          int wins = result.getInt("wins");
          int losses = result.getInt("losses");
          int invalid = result.getInt("invalid");
          profiles.add(new Profile(nick, rating, wins, losses, invalid, revision));
        }
        Profile[] profile_array = new Profile[profiles.size()];
        for (int i = 0; i < profile_array.length; i++) profile_array[i] = profiles.get(i);

        return profile_array;
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getProfiles", e);
      throw new RuntimeException(e);
    }
  }

  public @Nullable Profile getProfile(String username, String nick, int revision) {
    try (Connection conn = dbUtils.createDatabaseConnection()) {
      return getProfile(conn, username, nick, revision);
    } catch (SQLException e) {
      return null;
    }
  }

  private @Nullable Profile getProfile(Connection conn, String username, String nick, int revision)
      throws SQLException {
    try (PreparedStatement stmt =
        conn.prepareStatement(
            "SELECT rating, wins, losses, invalid FROM profiles P, registrations R WHERE P.reg_id = R.id AND R.username = ? AND P.nick = ?")) {
      stmt.setString(1, username);
      stmt.setString(2, nick);
      try (ResultSet result = stmt.executeQuery()) {
        if (result.next()) {
          int rating = result.getInt("rating");
          int wins = result.getInt("wins");
          int losses = result.getInt("losses");
          int invalid = result.getInt("invalid");
          return new Profile(nick, rating, wins, losses, invalid, revision);
        }
        return null;
      }
    }
  }

  public void setLastUsedProfile(String username, String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("UPDATE registrations SET last_used_profile = ? WHERE username = ?")) {
      stmt.setString(1, nick);
      stmt.setString(2, username);
      int row_count = stmt.executeUpdate();
      assert row_count == 1;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "setLastUsedProfile", e);
      throw new RuntimeException(e);
    }
  }

  public String getLastUsedProfile(String username) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT last_used_profile FROM registrations R WHERE R.username = ?")) {
      stmt.setString(1, username);
      try (ResultSet result = stmt.executeQuery()) {
        result.next();
        String nick = result.getString("last_used_profile");
        return nick;
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getLastUsedProfile", e);
      throw new RuntimeException(e);
    }
  }

  private int getRegID(Connection conn, String username) throws SQLException {
    try (PreparedStatement stmt = conn.prepareStatement("SELECT id FROM registrations R WHERE R.username = ?")) {
      stmt.setString(1, username);
      try (ResultSet result = stmt.executeQuery()) {
        result.next();
        return result.getInt("id");
      }
    }
  }

  public boolean nickExists(String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT nick FROM profiles P WHERE lower(P.nick) = lower(?)")) {
      stmt.setString(1, nick);
      try (ResultSet result = stmt.executeQuery()) {
        boolean nick_exists = result.next();
        return nick_exists;
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public void saveGameReport(int game_id, int tick, int[] team_score) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO game_reports (game_id, tick, team1, team2, team3, team4, team5, team6) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
      stmt.setInt(1, game_id);
      stmt.setInt(2, tick);
      stmt.setInt(3, team_score[0]);
      stmt.setInt(4, team_score[1]);
      stmt.setInt(5, team_score[2]);
      stmt.setInt(6, team_score[3]);
      stmt.setInt(7, team_score[4]);
      stmt.setInt(8, team_score[5]);
      int row_count = stmt.executeUpdate();
      assert row_count == 1;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createProfile", e);
      throw new RuntimeException(e);
    }
  }

  public void logPriority(int game_id, String nick1, String nick2, int priority) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO connections (game_id, nick1, nick2, priority) " + "VALUES (?, ?, ?, ?)")) {
      stmt.setInt(1, game_id);
      stmt.setString(2, nick1);
      stmt.setString(3, nick2);
      stmt.setInt(4, priority);
      int row_count = stmt.executeUpdate();
      assert row_count == 1;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "logPriority", e);
      throw new RuntimeException(e);
    }
  }

  public void createProfile(String username, String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO profiles (reg_id, nick, rating, wins, losses, invalid) " + "VALUES (?, ?, 1000, 0, 0, 0)")) {
      stmt.setInt(1, getRegID(conn, username));
      stmt.setString(2, nick);
      int row_count = stmt.executeUpdate();
      assert row_count == 1;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createProfile", e);
      throw new RuntimeException(e);
    }
  }

  public void deleteProfile(String username, String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection()) {
      conn.setAutoCommit(false);
      try {
        Profile profile = getProfile(conn, username, nick, -1);
        if (profile != null) {
          int reg_id = getRegID(conn, username);
          try (PreparedStatement stmt =
              conn.prepareStatement(
                  "INSERT INTO deleted_profiles (reg_id, nick, rating, wins, losses, invalid) "
                      + "VALUES (?, ?, ?, ?, ?, ?)")) {
            stmt.setInt(1, reg_id);
            stmt.setString(2, profile.nick());
            stmt.setInt(3, profile.rating());
            stmt.setInt(4, profile.wins());
            stmt.setInt(5, profile.losses());
            stmt.setInt(6, profile.invalid());
            int row_count = stmt.executeUpdate();
            assert row_count == 1 : row_count;
          }
          try (PreparedStatement stmt = conn.prepareStatement("DELETE FROM profiles WHERE nick = ?")) {
            stmt.setString(1, nick);
            int row_count = stmt.executeUpdate();
            assert row_count == 1 : row_count;
          }
        }
        conn.commit();
      } catch (SQLException e) {
        try {
          conn.rollback();
        } catch (SQLException rollbackException) {
          e.addSuppressed(rollbackException);
        }
        MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "deleteProfile", e);
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "deleteProfile", e);
    }
  }

  public void increaseLosses(String nick) {
    increaseField("losses", nick);
  }

  public void increaseWins(String nick) {
    increaseField("wins", nick);
  }

  public void increaseInvalidGames(String nick) {
    increaseField("invalid", nick);
  }

  public void increaseField(String field, String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("UPDATE profiles SET " + field + " = " + field + " + 1 WHERE nick = ?")) {
      stmt.setString(1, nick);
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "update" + field, e);
    }
  }

  public void updateRating(String nick, int rating_delta) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("UPDATE profiles SET rating = rating + ? WHERE nick = ?")) {
      stmt.setInt(1, rating_delta);
      stmt.setString(2, nick);
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "updateRating", e);
    }
  }

  public int getWins(String nick) throws SQLException {
    return getIntField("wins", nick);
  }

  public int getRating(String nick) throws SQLException {
    return getIntField("rating", nick);
  }

  public int getIntField(String int_field, String nick) throws SQLException {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT " + int_field + " FROM profiles P WHERE P.nick = ?")) {
      stmt.setString(1, nick);
      try (ResultSet result = stmt.executeQuery()) {
        result.next();
        return result.getInt(int_field);
      }
    }
  }

  public String getSetting(String setting) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT value FROM settings S WHERE S.property = ?")) {
      stmt.setString(1, setting);
      try (ResultSet result = stmt.executeQuery()) {
        result.next();
        return result.getString("value");
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getSetting", e);
      throw new RuntimeException(e);
    }
  }

  public int getSettingsInt(String setting) {
    try {
      String value = getSetting(setting);
      return Integer.parseInt(value);
    } catch (Exception e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getSettingsInt", e);
      throw new IllegalStateException("Configuration error for setting: " + setting, e);
    }
  }

  public RankingEntry[] getTopRankings(int number) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "SELECT nick, rating, wins, losses, invalid FROM profiles P WHERE P.wins >= "
                    + GameSession.MIN_WINS_FOR_RANKING
                    + " ORDER BY rating DESC, (wins - losses) DESC, wins DESC LIMIT ?")) {
      stmt.setInt(1, number);
      try (ResultSet result = stmt.executeQuery()) {
        List<RankingEntry> rankings = new ArrayList<>();
        int index = 1;
        while (result.next()) {
          String nick = result.getString("nick").trim();
          int rating = result.getInt("rating");
          int wins = result.getInt("wins");
          int losses = result.getInt("losses");
          int invalid = result.getInt("invalid");
          rankings.add(new RankingEntry(index++, nick, rating, wins, losses, invalid));
        }
        RankingEntry[] ranking_array = new RankingEntry[rankings.size()];
        for (int i = 0; i < ranking_array.length; i++) ranking_array[i] = (RankingEntry) rankings.get(i);

        return ranking_array;
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getTopRankings", e);
      return new RankingEntry[0];
    }
  }

  public int createGame(Game game, String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection()) {
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO games (player1_name, time_create, name, rated, speed, size, hills, trees, resources, mapcode, status) "
                  + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
        stmt.setString(1, nick);
        stmt.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
        stmt.setString(3, game.name());
        if (game.rated()) stmt.setString(4, "Y");
        else stmt.setString(4, "N");
        stmt.setInt(5, game.gamespeed().ordinal());
        stmt.setInt(6, game.size().ordinal() + 1);
        stmt.setInt(7, game.hills());
        stmt.setInt(8, game.trees());
        stmt.setInt(9, game.supplies());
        stmt.setString(10, game.mapcode());
        stmt.setString(11, "created");

        int row_count = stmt.executeUpdate();
        assert row_count == 1 : row_count;
      }
      try (PreparedStatement stmt = conn.prepareStatement("SELECT last_insert_rowid()");
          ResultSet result = stmt.executeQuery()) {
        result.next();
        return result.getInt(1);
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createGame", e);
      return -1;
    }
  }

  public void initDropGames() {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("UPDATE games SET status = ? WHERE status = ?")) {
      stmt.setString(1, "dropped");
      stmt.setString(2, "created");
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "initDropGames", e);
    }
  }

  public void dropGame(String nick) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("UPDATE games SET status = ? WHERE player1_name = ? AND status = ?")) {
      stmt.setString(1, "dropped");
      stmt.setString(2, nick);
      stmt.setString(3, "created");
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "dropGame", e);
    }
  }

  public void startGame(TimestampedGameSession tgs, MatchmakingServer server) {
    GameSession session = tgs.getSession();
    List<Participant> participants = session.participants();
    String participant_sql = "";
    for (int i = 0; i < participants.size(); i++)
      participant_sql =
          participant_sql
              + "player"
              + (i + 1)
              + "_name = ?, player"
              + (i + 1)
              + "_race = ?, player"
              + (i + 1)
              + "_team = ?, ";

    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("UPDATE games SET " + participant_sql + "time_start = ?, status = ? WHERE id = ?")) {
      int index = 1;
      for (int i = 0; i < participants.size(); i++) {
        Participant participant = participants.get(i);
        String nick = "Unknown";
        Client client = server.getClientFromID(participant.matchId());
        if (client != null) {
          Profile profile = client.getProfile();
          if (profile != null) {
            nick = profile.nick();
          }
        }
        stmt.setString(index++, nick);
        if (participant.faction() == 0) stmt.setString(index++, "N");
        else stmt.setString(index++, "V");

        stmt.setInt(index++, participant.team());
      }
      stmt.setTimestamp(index++, new Timestamp(System.currentTimeMillis()));
      stmt.setString(index++, "started");
      stmt.setInt(index++, tgs.getDatabaseID());
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "startGame", e);
    }
  }

  public void endGame(TimestampedGameSession tgs, long end_time, int winner) {
    GameSession session = tgs.getSession();
    List<Participant> participants = session.participants();

    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt =
            conn.prepareStatement("UPDATE games SET time_stop = ?, status = ?, winner = ? WHERE id = ?")) {
      stmt.setTimestamp(1, new Timestamp(end_time));
      stmt.setString(2, "completed");
      stmt.setInt(3, winner);
      stmt.setInt(4, tgs.getDatabaseID());
      int result = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "endGame", e);
    }
  }

  public void profileOnline(String nick) {
    MatchmakingServer.getLogger().info("profileOnline '" + nick + "'");
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("INSERT INTO online_profiles (nick) VALUES (?)")) {
      stmt.setString(1, nick);
      int row_count = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOnline", e);
    }
  }

  public void profileOffline(String nick) {
    MatchmakingServer.getLogger().info("profileOffline '" + nick + "'");
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("DELETE FROM online_profiles WHERE nick = ?")) {
      stmt.setString(1, nick);
      int row_count = stmt.executeUpdate();
      assert row_count == 1 : row_count;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOffline", e);
    }
  }

  public void profileSetGame(String nick, int game_id) {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("UPDATE online_profiles SET game_id = ? WHERE nick = ?")) {
      stmt.setInt(1, game_id);
      stmt.setString(2, nick);
      int row_count = stmt.executeUpdate();
      assert row_count == 1 : row_count + " nick = '" + nick + "' | game_id = " + game_id;
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOffline", e);
    }
  }

  public void clearOnlineProfiles() {
    try (Connection conn = dbUtils.createDatabaseConnection();
        PreparedStatement stmt = conn.prepareStatement("DELETE FROM online_profiles")) {
      int row_count = stmt.executeUpdate();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "clearOnlineProfiles", e);
    }
  }
}
