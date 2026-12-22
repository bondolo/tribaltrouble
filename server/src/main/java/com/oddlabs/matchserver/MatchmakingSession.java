package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.wire.MatchmakingRequest;
import com.oddlabs.matchmaking.wire.MatchmakingResponse;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.Task;
import com.oddlabs.net.TaskCallback;
import java.io.IOException;
import java.net.InetAddress;
import java.sql.SQLException;
import java.util.logging.Level;
import org.jspecify.annotations.Nullable;

/// Per-connection handler transitioning an incoming matchmaking socket from authentication to an active [Client].
final class MatchmakingSession implements MessageChannelHandler<MatchmakingResponse, MatchmakingRequest> {
  /// Selector-owned state for the unauthenticated-to-authenticated transition.
  private enum AuthState {
    IDLE,
    AUTHENTICATING,
    AUTHENTICATED,
    CLOSING
  }

  private final MatchmakingServer server;
  private final MessageChannel<MatchmakingResponse, MatchmakingRequest> channel;
  private final Authenticator authenticator;
  private final InetAddress remote_address;
  private final int host_id;
  private @Nullable Client client;
  private @Nullable Task pendingAuthTask;
  private AuthState authState = AuthState.IDLE;
  private boolean preAuthSlotHeld = true;
  private boolean closed;

  MatchmakingSession(
      MatchmakingServer server,
      MessageChannel<MatchmakingResponse, MatchmakingRequest> channel,
      InetAddress remoteAddress,
      int hostId) {
    this.server = server;
    this.channel = channel;
    this.authenticator = new Authenticator(server);
    this.remote_address = remoteAddress;
    this.host_id = hostId;
  }

  @Override
  public void handle(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel, MatchmakingRequest request) {
    String operation = request.getClass().getSimpleName();
    try {
      switch (authState) {
        case IDLE -> handleUnauthenticatedRequest(request);
        case AUTHENTICATING -> {
          MatchmakingServer.getLogger().warning("Pipelined authentication request; closing session");
          close();
        }
        case AUTHENTICATED -> {
          Client authenticatedClient = client;
          if (authenticatedClient == null) {
            close();
          } else {
            authenticatedClient.handleRequest(request);
          }
        }
        case CLOSING -> {}
      }
    } catch (SQLException e) {
      handleDatabaseFailure(e, operation);
    }
  }

  private void handleUnauthenticatedRequest(MatchmakingRequest request) throws SQLException {
    switch (request) {
      case MatchmakingRequest.LoginRequest loginRequest -> startAuthentication(request, loginRequest.protocolVersion());
      case MatchmakingRequest.CreateUser createUser -> startAuthentication(request, createUser.protocolVersion());
      case MatchmakingRequest.LoginAsGuest loginAsGuest -> startAuthentication(request, loginAsGuest.protocolVersion());
      default -> {
        MatchmakingServer.getLogger().warning("Pre-auth request rejected: " + request.getClass().getSimpleName());
        close();
      }
    }
  }

  private void startAuthentication(MatchmakingRequest request, int protocolVersion) throws SQLException {
    if (protocolVersion != MatchmakingRequest.PROTOCOL_VERSION) {
      authState = AuthState.CLOSING;
      channel.send(
          new MatchmakingResponse.UnsupportedProtocolVersion(MatchmakingRequest.PROTOCOL_VERSION, protocolVersion));
      return;
    }
    switch (request) {
      case MatchmakingRequest.LoginRequest loginRequest -> {
        if (!loginRequest.login().isValid()) {
          close();
          return;
        }
      }
      case MatchmakingRequest.CreateUser createUser -> {
        if (createUser.login().passwordDigest().isEmpty()) {
          close();
          return;
        }
      }
      case MatchmakingRequest.LoginAsGuest _ -> {}
      default -> throw new IllegalArgumentException("Not an authentication request");
    }
    authState = AuthState.AUTHENTICATING;
    pendingAuthTask =
        server
            .getTaskThread()
            .addTask(
                () -> authenticator.authenticate(request),
                new TaskCallback<>() {
                  @Override
                  public void taskCompleted(Authenticator.AuthOutcome result) {
                    authenticationCompleted(result);
                  }

                  @Override
                  public void taskFailed(Throwable e) {
                    authenticationFailed(e);
                  }
                });
  }

  private void authenticationCompleted(Authenticator.AuthOutcome outcome) {
    if (authState != AuthState.AUTHENTICATING) {
      return;
    }
    pendingAuthTask = null;
    switch (outcome) {
      case Authenticator.Authenticated authenticated -> authenticate(authenticated);
      case Authenticator.Rejected rejected -> {
        authState = AuthState.IDLE;
        channel.send(new MatchmakingResponse.LoginError(rejected.error()));
      }
      case Authenticator.Overloaded overloaded -> {
        server.logAuthOverload(overloaded.reason());
        closeAfterAuthenticationFailure("overloaded authentication");
      }
      case Authenticator.DatabaseFailure failure -> handleDatabaseFailure(failure.cause(), failure.operation());
    }
  }

  private void authenticate(Authenticator.Authenticated outcome) {
    String username = outcome.guest() ? server.nextGuestUsername() : outcome.username();
    if (username == null) {
      throw new IllegalStateException("Authenticated account has no username");
    }
    authState = AuthState.AUTHENTICATED;
    releasePreAuthSlot();
    try {
      client = server.loginClient(remote_address, username, channel, outcome.guest(), outcome.revision(), host_id);
      channel.send(new MatchmakingResponse.LoginOk(username, host_id));
    } catch (SQLException e) {
      handleDatabaseFailure(e, "login client");
    }
  }

  private void authenticationFailed(Throwable failure) {
    if (authState != AuthState.AUTHENTICATING) {
      return;
    }
    pendingAuthTask = null;
    if (failure instanceof SQLException databaseFailure) {
      handleDatabaseFailure(databaseFailure, "authentication task");
      return;
    }
    MatchmakingServer.getLogger().log(Level.SEVERE, "Authentication task failed; closing connection", failure);
    closeAfterAuthenticationFailure("authentication task failure");
  }

  private void closeAfterAuthenticationFailure(String operation) {
    try {
      close();
    } catch (SQLException e) {
      MatchmakingServer.getLogger().log(Level.SEVERE, "Failed to close session after " + operation, e);
    }
  }

  @Override
  public void writeBufferDrained(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel) {
    if (authState == AuthState.CLOSING) {
      try {
        close();
      } catch (SQLException e) {
        handleDatabaseFailure(e, "authentication close after response");
      }
    }
  }

  @Override
  public void error(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel, IOException e) {
    handleDisconnect(e);
  }

  @Override
  public void closed(MessageChannel<MatchmakingResponse, MatchmakingRequest> channel) {
    if (closed) {
      return;
    }
    try {
      close();
    } catch (SQLException e) {
      handleDatabaseFailure(e, "clean connection close");
    }
  }

  private void handleDisconnect(IOException e) {
    if (closed) {
      return;
    }
    closed = true;
    authState = AuthState.CLOSING;
    cancelPendingAuthTask();
    releasePreAuthSlot();
    server.removeSession(this);
    try {
      if (client != null) {
        client.handleError(e);
      } else {
        channel.close();
        MatchmakingServer.getLogger().warning("Authentication connection closed: " + e);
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
    if (closed) {
      return;
    }
    closed = true;
    authState = AuthState.CLOSING;
    cancelPendingAuthTask();
    releasePreAuthSlot();
    server.removeSession(this);
    if (client != null) {
      client.close();
    } else {
      channel.close();
    }
  }

  private void cancelPendingAuthTask() {
    Task task = pendingAuthTask;
    pendingAuthTask = null;
    if (task != null) {
      task.cancel();
    }
  }

  private void releasePreAuthSlot() {
    if (preAuthSlotHeld) {
      preAuthSlotHeld = false;
      server.releasePreAuthSlot(remote_address);
    }
  }
}
