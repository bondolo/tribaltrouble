package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.wire.MatchmakingRequest;
import com.oddlabs.util.PasswordHashOverloadedException;
import java.sql.SQLException;
import org.jspecify.annotations.Nullable;

/// Authentication handler for incoming matchmaking connections.
final class Authenticator {
  private final MatchmakingServer server;

  Authenticator(MatchmakingServer server) {
    this.server = server;
  }

  /// Result delivered from an authentication worker to the selector thread.
  sealed interface AuthOutcome permits Authenticated, Rejected, Overloaded, DatabaseFailure {}

  /// Successful authentication result, with a null username reserved for guest sessions.
  record Authenticated(@Nullable String username, boolean guest, int revision) implements AuthOutcome {}

  /// Protocol-level authentication rejection returned to the client.
  record Rejected(MatchmakingError error) implements AuthOutcome {}

  /// Authentication failure caused by bounded password-hash capacity.
  record Overloaded(String reason) implements AuthOutcome {}

  /// Database failure that must be handled on the selector thread.
  record DatabaseFailure(SQLException cause, String operation) implements AuthOutcome {}

  static void checkUsername(String name, DBInterface database) throws InvalidUsernameException, SQLException {
    int min_username_length = database.getSettingsInt("min_username_length");
    if (name.length() < min_username_length) {
      throw new InvalidUsernameException(MatchmakingError.USERNAME_TOO_SHORT);
    }

    int max_username_length = database.getSettingsInt("max_username_length");
    if (name.length() > max_username_length) {
      throw new InvalidUsernameException(MatchmakingError.USERNAME_TOO_LONG);
    }

    String allowed_chars = database.getSetting("allowed_chars");
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (allowed_chars.indexOf(c) == -1) {
        throw new InvalidUsernameException(MatchmakingError.USERNAME_INVALID_CHARACTERS);
      }
    }
  }

  AuthOutcome authenticate(MatchmakingRequest request) {
    return switch (request) {
      case MatchmakingRequest.LoginRequest loginRequest -> authenticateLogin(loginRequest);
      case MatchmakingRequest.CreateUser createUser -> authenticateCreateUser(createUser);
      case MatchmakingRequest.LoginAsGuest loginAsGuest -> authenticateGuest(loginAsGuest);
      default -> throw new IllegalArgumentException("Not an authentication request");
    };
  }

  private AuthOutcome authenticateCreateUser(MatchmakingRequest.CreateUser request) {
    Login login = request.login();
    LoginDetails loginDetails = request.loginDetails();
    try {
      if (!revisionOK(request.revision())) {
        return new Rejected(MatchmakingError.USER_VERSION_TOO_OLD);
      }
      checkUsername(login.username(), server.getDatabase());
    } catch (InvalidUsernameException e) {
      return new Rejected(e.getError());
    } catch (SQLException e) {
      return new DatabaseFailure(e, "registration validation");
    }
    if (!loginDetails.isValid()) {
      return new Rejected(MatchmakingError.USER_INVALID_EMAIL);
    }
    try {
      if (server.getDatabase().usernameExists(login.username())) {
        return new Rejected(MatchmakingError.USERNAME_ALREADY_EXISTS);
      }
      if (!server.getDatabase().createUserIfAbsent(login, loginDetails, null)) {
        return new Rejected(MatchmakingError.USERNAME_ALREADY_EXISTS);
      }
      return new Authenticated(login.username(), false, request.revision());
    } catch (PasswordHashOverloadedException e) {
      return new Overloaded("Password hash admission unavailable");
    } catch (SQLException e) {
      return new DatabaseFailure(e, "account registration");
    }
  }

  private AuthOutcome authenticateLogin(MatchmakingRequest.LoginRequest request) {
    Login login = request.login();
    String username = login.username().trim();
    try {
      if (!revisionOK(request.revision())) {
        return new Rejected(MatchmakingError.USER_VERSION_TOO_OLD);
      }
      if (!server.getDatabase().queryUser(username, login.passwordDigest())) {
        return new Rejected(MatchmakingError.USER_NO_SUCH_USER);
      }
      return new Authenticated(username, false, request.revision());
    } catch (PasswordHashOverloadedException e) {
      return new Overloaded("Password hash admission unavailable");
    } catch (SQLException e) {
      return new DatabaseFailure(e, "account login");
    }
  }

  private AuthOutcome authenticateGuest(MatchmakingRequest.LoginAsGuest request) {
    try {
      if (!revisionOK(request.revision())) {
        return new Rejected(MatchmakingError.USER_VERSION_TOO_OLD);
      }
      return new Authenticated(null, true, request.revision());
    } catch (SQLException e) {
      return new DatabaseFailure(e, "guest revision lookup");
    }
  }

  private boolean revisionOK(int revision) throws SQLException {
    return revision >= server.getDatabase().getSettingsInt("revision");
  }
}
