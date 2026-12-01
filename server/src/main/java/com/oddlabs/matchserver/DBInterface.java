package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.util.PasswordHasher;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Database queries and persistence operations for matchmaking services.
public final class DBInterface {

  public static boolean usernameExists(String username) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("SELECT username FROM registrations R WHERE lower(R.username) = lower(?)");
      try {
        stmt.setString(1, username);
        ResultSet result = stmt.executeQuery();
        try {
          boolean user_exists = result.next();
          return user_exists;
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public static void createUser(Login login, LoginDetails login_details, @Nullable String reg_key) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("INSERT INTO registrations (username, email, password) VALUES (?, ?, ?)");
      try {
        stmt.setString(1, login.username());
        stmt.setString(2, login_details.email());
        stmt.setString(3, PasswordHasher.hash(login.passwordDigest()));
        int row_count = stmt.executeUpdate();
        assert row_count == 1;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createUser", e);
      throw new RuntimeException(e);
    }
  }

  public static boolean queryUser(String username, String password) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "SELECT password FROM registrations R WHERE lower(R.username) = lower(?) AND NOT R.disabled AND NOT R.banned");
      try {
        stmt.setString(1, username);
        ResultSet result = stmt.executeQuery();
        try {
          if (!result.next()) {
            PasswordHasher.dummyVerify(password);
            return false;
          }
          return PasswordHasher.verify(password, result.getString("password"));
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public static Profile[] getProfiles(String username, int revision) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "SELECT nick, rating, wins, losses, invalid FROM profiles P, registrations R WHERE P.reg_id = R.id AND R.username = ?");
      try {
        stmt.setString(1, username);
        ResultSet result = stmt.executeQuery();
        try {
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
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getProfiles", e);
      throw new RuntimeException(e);
    }
  }

  public static Profile getProfile(String username, String nick, int revision) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "SELECT rating, wins, losses, invalid FROM profiles P, registrations R WHERE P.reg_id = R.id AND R.username = ? AND P.nick = ?");
      try {
        stmt.setString(1, username);
        stmt.setString(2, nick);
        ResultSet result = stmt.executeQuery();
        try {
          if (result.next()) {
            int rating = result.getInt("rating");
            int wins = result.getInt("wins");
            int losses = result.getInt("losses");
            int invalid = result.getInt("invalid");
            return new Profile(nick, rating, wins, losses, invalid, revision);
          }
          return null;
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      return null;
    }
  }

  public static void setLastUsedProfile(String username, String nick) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("UPDATE registrations SET last_used_profile = ? WHERE username = ?");
      try {
        stmt.setString(1, nick);
        stmt.setString(2, username);
        int row_count = stmt.executeUpdate();
        assert row_count == 1;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "setLastUsedProfile", e);
      throw new RuntimeException(e);
    }
  }

  public static String getLastUsedProfile(String username) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("SELECT last_used_profile FROM registrations R WHERE R.username = ?");
      try {
        stmt.setString(1, username);
        ResultSet result = stmt.executeQuery();
        try {
          result.next();
          String nick = result.getString("last_used_profile");
          return nick;
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getLastUsedProfile", e);
      throw new RuntimeException(e);
    }
  }

  private static int getRegID(String username) {
    try {
      PreparedStatement stmt = DBUtils.createStatement("SELECT id FROM registrations R WHERE R.username = ?");
      try {
        stmt.setString(1, username);
        ResultSet result = stmt.executeQuery();
        try {
          result.next();
          return result.getInt("id");
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "private getRegID", e);
      throw new RuntimeException(e);
    }
  }

  public static boolean nickExists(String nick) {
    try {
      PreparedStatement stmt = DBUtils.createStatement("SELECT nick FROM profiles P WHERE lower(P.nick) = lower(?)");
      try {
        stmt.setString(1, nick);
        ResultSet result = stmt.executeQuery();
        try {
          boolean nick_exists = result.next();
          return nick_exists;
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "queryUser", e);
      throw new RuntimeException(e);
    }
  }

  public static void saveGameReport(int game_id, int tick, int[] team_score) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "INSERT INTO game_reports (game_id, tick, team1, team2, team3, team4, team5, team6) "
                  + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)");
      try {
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
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createProfile", e);
      throw new RuntimeException(e);
    }
  }

  public static void logPriority(int game_id, String nick1, String nick2, int priority) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("INSERT INTO connections (game_id, nick1, nick2, priority) " + "VALUES (?, ?, ?, ?)");
      try {
        stmt.setInt(1, game_id);
        stmt.setString(2, nick1);
        stmt.setString(3, nick2);
        stmt.setInt(4, priority);
        int row_count = stmt.executeUpdate();
        assert row_count == 1;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "logPriority", e);
      throw new RuntimeException(e);
    }
  }

  public static void createProfile(String username, String nick) {
    int reg_id = getRegID(username);
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "INSERT INTO profiles (reg_id, nick, rating, wins, losses, invalid) " + "VALUES (?, ?, 1000, 0, 0, 0)");
      try {
        stmt.setInt(1, reg_id);
        stmt.setString(2, nick);
        int row_count = stmt.executeUpdate();
        assert row_count == 1;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createProfile", e);
      throw new RuntimeException(e);
    }
  }

  public static void deleteProfile(String username, String nick) {
    Profile profile = getProfile(username, nick, -1);
    if (profile != null) {
      int reg_id = getRegID(username);
      try {
        PreparedStatement stmt =
            DBUtils.createStatement(
                "INSERT INTO deleted_profiles (reg_id, nick, rating, wins, losses, invalid) "
                    + "VALUES (?, ?, ?, ?, ?, ?)");
        try {
          stmt.setInt(1, reg_id);
          stmt.setString(2, profile.nick());
          stmt.setInt(3, profile.rating());
          stmt.setInt(4, profile.wins());
          stmt.setInt(5, profile.losses());
          stmt.setInt(6, profile.invalid());
          int row_count = stmt.executeUpdate();
          assert row_count == 1 : row_count;
        } finally {
          stmt.getConnection().close();
        }
      } catch (SQLException e) {
        MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "deleteProfile INSERT", e);
      }
      // drop profile
      try {
        PreparedStatement stmt = DBUtils.createStatement("DELETE FROM profiles WHERE nick = ?");
        try {
          stmt.setString(1, nick);
          int row_count = stmt.executeUpdate();
          assert row_count == 1 : row_count;
        } finally {
          stmt.getConnection().close();
        }
      } catch (SQLException e) {
        MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "deleteProfile DELETE", e);
      }
    }
  }

  public static void increaseLosses(String nick) {
    increaseField("losses", nick);
  }

  public static void increaseWins(String nick) {
    increaseField("wins", nick);
  }

  public static void increaseInvalidGames(String nick) {
    increaseField("invalid", nick);
  }

  public static void increaseField(String field, String nick) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("UPDATE profiles SET " + field + " = " + field + " + 1 WHERE nick = ?");
      try {
        stmt.setString(1, nick);
        int result = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "update" + field, e);
    }
  }

  public static void updateRating(String nick, int rating_delta) {
    try {
      PreparedStatement stmt = DBUtils.createStatement("UPDATE profiles SET rating = rating + ? WHERE nick = ?");
      try {
        stmt.setInt(1, rating_delta);
        stmt.setString(2, nick);
        int result = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "updateRating", e);
    }
  }

  public static int getWins(String nick) throws SQLException {
    return getIntField("wins", nick);
  }

  public static int getRating(String nick) throws SQLException {
    return getIntField("rating", nick);
  }

  public static int getIntField(String int_field, String nick) throws SQLException {
    //		try {
    PreparedStatement stmt = DBUtils.createStatement("SELECT " + int_field + " FROM profiles P WHERE P.nick = ?");
    try {
      stmt.setString(1, nick);
      ResultSet result = stmt.executeQuery();
      try {
        result.next();
        return result.getInt(int_field);
      } finally {
        result.close();
      }
    } finally {
      stmt.getConnection().close();
    }
    /*		} catch (SQLException e) {
    	MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getIntField", e);
    	return 0;
    }*/
  }

  public static String getSetting(String setting) {
    try {
      PreparedStatement stmt = DBUtils.createStatement("SELECT value FROM settings S WHERE S.property = ?");
      try {
        stmt.setString(1, setting);
        ResultSet result = stmt.executeQuery();
        try {
          result.next();
          return result.getString("value");
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getSetting", e);
      throw new RuntimeException(e);
    }
  }

  public static int getSettingsInt(String setting) {
    try {
      String value = getSetting(setting);
      return Integer.parseInt(value);
    } catch (Exception e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getSettingsInt", e);
      throw new IllegalStateException("Configuration error for setting: " + setting, e);
    }
  }

  public static RankingEntry[] getTopRankings(int number) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "SELECT nick, rating, wins, losses, invalid FROM profiles P WHERE P.wins >= "
                  + GameSession.MIN_WINS_FOR_RANKING
                  + " ORDER BY rating DESC, (wins - losses) DESC, wins DESC LIMIT ?");
      try {
        stmt.setInt(1, number);
        ResultSet result = stmt.executeQuery();
        try {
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
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "getTopRankings", e);
      return new RankingEntry[0];
    }
  }

  public static int createGame(Game game, String nick) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement(
              "INSERT INTO games (player1_name, time_create, name, rated, speed, size, hills, trees, resources, mapcode, status) "
                  + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
      try {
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
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createGame", e);
      return -1;
    }
    try {
      PreparedStatement stmt = DBUtils.createStatement("SELECT id FROM games WHERE player1_name = ? AND status = ?");
      try {
        stmt.setString(1, nick);
        stmt.setString(2, "created");
        ResultSet result = stmt.executeQuery();
        try {
          result.next();
          return result.getInt("id");
        } finally {
          result.close();
        }
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "createGame", e);
      return -1;
    }
  }

  public static void initDropGames() {
    try {
      PreparedStatement stmt = DBUtils.createStatement("UPDATE games SET status = ? WHERE status = ?");
      try {
        stmt.setString(1, "dropped");
        stmt.setString(2, "created");
        int result = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "initDropGames", e);
    }
  }

  public static void dropGame(String nick) {
    try {
      PreparedStatement stmt =
          DBUtils.createStatement("UPDATE games SET status = ? WHERE player1_name = ? AND status = ?");
      try {
        stmt.setString(1, "dropped");
        stmt.setString(2, nick);
        stmt.setString(3, "created");
        int result = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "dropGame", e);
    }
  }

  public static void startGame(TimestampedGameSession tgs, MatchmakingServer server) {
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

    try {
      PreparedStatement stmt =
          DBUtils.createStatement("UPDATE games SET " + participant_sql + "time_start = ?, status = ? WHERE id = ?");
      try {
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
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "startGame", e);
    }
  }

  public static void endGame(TimestampedGameSession tgs, long end_time, int winner) {
    GameSession session = tgs.getSession();
    List<Participant> participants = session.participants();

    try {
      PreparedStatement stmt =
          DBUtils.createStatement("UPDATE games SET time_stop = ?, status = ?, winner = ? WHERE id = ?");
      try {
        stmt.setTimestamp(1, new Timestamp(end_time));
        stmt.setString(2, "completed");
        stmt.setInt(3, winner);
        stmt.setInt(4, tgs.getDatabaseID());
        int result = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "endGame", e);
    }
  }

  public static void profileOnline(String nick) {
    MatchmakingServer.getLogger().info("profileOnline '" + nick + "'");
    try {
      PreparedStatement stmt = DBUtils.createStatement("INSERT INTO online_profiles (nick) VALUES (?)");
      try {
        stmt.setString(1, nick);
        int row_count = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOnline", e);
    }
  }

  public static void profileOffline(String nick) {
    MatchmakingServer.getLogger().info("profileOffline '" + nick + "'");
    try {
      PreparedStatement stmt = DBUtils.createStatement("DELETE FROM online_profiles WHERE nick = ?");
      try {
        stmt.setString(1, nick);
        int row_count = stmt.executeUpdate();
        assert row_count == 1 : row_count;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOffline", e);
    }
  }

  public static void profileSetGame(String nick, int game_id) {
    try {
      PreparedStatement stmt = DBUtils.createStatement("UPDATE online_profiles SET game_id = ? WHERE nick = ?");
      try {
        stmt.setInt(1, game_id);
        stmt.setString(2, nick);
        int row_count = stmt.executeUpdate();
        assert row_count == 1 : row_count + " nick = '" + nick + "' | game_id = " + game_id;
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "profileOffline", e);
    }
  }

  public static void clearOnlineProfiles() {
    try {
      PreparedStatement stmt = DBUtils.createStatement("DELETE FROM online_profiles");
      try {
        int row_count = stmt.executeUpdate();
      } finally {
        stmt.getConnection().close();
      }
    } catch (SQLException e) {
      MatchmakingServer.getLogger().throwing(DBInterface.class.getName(), "clearOnlineProfiles", e);
    }
  }
}
