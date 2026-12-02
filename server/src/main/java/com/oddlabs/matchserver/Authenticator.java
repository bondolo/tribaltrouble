package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.net.MessageChannel;
import java.io.IOException;
import java.net.InetAddress;
import java.sql.SQLException;
import org.jspecify.annotations.Nullable;

/// Authentication handler for incoming matchmaking connections.
final class Authenticator {
  private final MatchmakingServer server;
  private final MessageChannel<MatchmakingResponse, MatchmakingRequest> channel;
  private final InetAddress remote_address;
  private final int host_id;
  private boolean closing;

  Authenticator(
      MatchmakingServer server,
      MessageChannel<MatchmakingResponse, MatchmakingRequest> channel,
      InetAddress remote_address,
      int host_id) {
    this.server = server;
    this.channel = channel;
    this.remote_address = remote_address;
    this.host_id = host_id;
  }

  void handleError(IOException e) {
    channel.close();
    MatchmakingServer.getLogger().warning("Exception e = " + e);
  }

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

  @Nullable Client createUser(MatchmakingRequest.CreateUser request) throws SQLException {
    if (!protocolVersionOK(request.protocolVersion())) {
      return null;
    }
    if (!revisionOK(request.revision())) {
      return null;
    }
    Login login = request.login();
    LoginDetails loginDetails = request.loginDetails();
    try {
      checkUsername(login.username(), server.getDatabase());
    } catch (InvalidUsernameException e) {
      channel.send(new MatchmakingResponse.LoginError(e.getError()));
      return null;
    }
    if (login.passwordDigest().isEmpty()) {
      channel.close();
      return null;
    }
    if (!loginDetails.isValid()) {
      channel.send(new MatchmakingResponse.LoginError(MatchmakingError.USER_INVALID_EMAIL));
      return null;
    }
    if (server.getDatabase().usernameExists(login.username())) {
      channel.send(new MatchmakingResponse.LoginError(MatchmakingError.USERNAME_ALREADY_EXISTS));
      return null;
    }
    server.getDatabase().createUser(login, loginDetails, null);
    MatchmakingServer.getLogger()
        .info("Created user " + login.username() + " with email address " + loginDetails.email());
    return doLogin(login.username(), false, request.revision());
  }

  @Nullable Client login(MatchmakingRequest.LoginRequest request) throws SQLException {
    if (!protocolVersionOK(request.protocolVersion())) {
      return null;
    }
    Login login = request.login();
    if (!login.isValid()) {
      channel.close();
      return null;
    }
    if (!revisionOK(request.revision())) {
      return null;
    }
    String username = login.username().trim();
    if (!server.getDatabase().queryUser(username, login.passwordDigest())) {
      channel.send(new MatchmakingResponse.LoginError(MatchmakingError.USER_NO_SUCH_USER));
      return null;
    }
    return doLogin(username, false, request.revision());
  }

  @Nullable Client loginAsGuest(MatchmakingRequest.LoginAsGuest request) throws SQLException {
    if (!protocolVersionOK(request.protocolVersion())) {
      return null;
    }
    if (!revisionOK(request.revision())) {
      return null;
    }
    String username = server.nextGuestUsername();
    return doLogin(username, true, request.revision());
  }

  boolean isClosing() {
    return closing;
  }

  private boolean protocolVersionOK(int actualVersion) {
    if (actualVersion != MatchmakingRequest.PROTOCOL_VERSION) {
      closing = true;
      channel.send(
          new MatchmakingResponse.UnsupportedProtocolVersion(MatchmakingRequest.PROTOCOL_VERSION, actualVersion));
      return false;
    }
    return true;
  }

  private boolean revisionOK(int revision) throws SQLException {
    if (revision < server.getDatabase().getSettingsInt("revision")) {
      channel.send(new MatchmakingResponse.LoginError(MatchmakingError.USER_VERSION_TOO_OLD));
      return false;
    }
    return true;
  }

  private Client doLogin(String username, boolean guest, int revision) throws SQLException {
    Client client = server.loginClient(remote_address, username, channel, guest, revision, host_id);
    channel.send(new MatchmakingResponse.LoginOk(username, host_id));
    return client;
  }
}
