package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import java.io.IOException;
import java.net.InetAddress;
import java.sql.SQLException;
import java.util.logging.Level;
import org.jspecify.annotations.Nullable;

/// Per-connection handler transitioning an incoming matchmaking socket from authentication to an active [Client].
final class MatchmakingSession implements MessageChannelHandler<MatchmakingResponse, MatchmakingRequest> {
  private final MatchmakingServer server;
  private final MessageChannel<MatchmakingResponse, MatchmakingRequest> channel;
  private final Authenticator authenticator;
  private final int host_id;
  private @Nullable Client client;

  MatchmakingSession(
      MatchmakingServer server,
      MessageChannel<MatchmakingResponse, MatchmakingRequest> channel,
      InetAddress remoteAddress,
      int hostId) {
    this.server = server;
    this.channel = channel;
    this.authenticator = new Authenticator(server, channel, remoteAddress, hostId);
    this.host_id = hostId;
  }

  @Override
  public void handle(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel, MatchmakingRequest request) {
    String operation = request.getClass().getSimpleName();
    try {
      if (client == null) {
        if (authenticator.isClosing()) {
          return;
        }
        switch (request) {
          case MatchmakingRequest.LoginRequest req -> client = authenticator.login(req);
          case MatchmakingRequest.CreateUser req -> client = authenticator.createUser(req);
          case MatchmakingRequest.LoginAsGuest req -> client = authenticator.loginAsGuest(req);
          default -> {
            MatchmakingServer.getLogger().warning("Pre-auth request rejected: " + request.getClass().getSimpleName());
            close();
          }
        }
      } else {
        client.handleRequest(request);
      }
    } catch (SQLException e) {
      handleDatabaseFailure(e, operation);
    }
  }

  @Override
  public void writeBufferDrained(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel) {
    if (client == null && authenticator.isClosing()) {
      try {
        close();
      } catch (SQLException e) {
        handleDatabaseFailure(e, "authentication close after response");
      }
    }
  }

  @Override
  public void error(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel, IOException e) {
    server.removeSession(this);
    try {
      if (client != null) {
        client.handleError(e);
      } else {
        authenticator.handleError(e);
      }
    } catch (SQLException databaseError) {
      String operation =
          client == null ? "authentication cleanup after connection error" : "client cleanup after connection error";
      handleDatabaseFailure(databaseError, operation);
    }
  }

  private void handleDatabaseFailure(SQLException failure, String operation) {
    try {
      close();
    } catch (SQLException closeFailure) {
      failure.addSuppressed(closeFailure);
    }
    MatchmakingServer.getLogger()
        .log(
            Level.SEVERE,
            "Database operation failed during "
                + operation
                + " for matchmaking session "
                + host_id
                + "; closing connection",
            failure);
  }

  void close() throws SQLException {
    server.removeSession(this);
    if (client != null) {
      client.close();
    } else {
      channel.close();
    }
  }
}
