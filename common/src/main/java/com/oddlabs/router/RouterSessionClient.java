package com.oddlabs.router;

import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.router.wire.RouterEvent;
import com.oddlabs.router.wire.RouterPacket;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Handles communication and state for a client connected to a router session.
final class RouterSessionClient implements MessageChannelHandler<RouterEvent, RouterPacket> {
  private final SessionManager sessionManager;
  private final MessageChannel<RouterEvent, RouterPacket> channel;
  private final Logger logger;
  private final Router router;
  private @Nullable JoinedSession joined;
  private @Nullable IOException pendingCloseError;

  RouterSessionClient(
      SessionManager sessionManager, MessageChannel<RouterEvent, RouterPacket> channel, Logger logger, Router router) {
    this.sessionManager = sessionManager;
    this.channel = channel;
    this.logger = logger;
    this.router = router;
  }

  @Nullable Session getSession() {
    return joined != null ? joined.session() : null;
  }

  void sendEncodedEvent(EncodedMessage<RouterEvent> encodedEvent) {
    channel.send(encodedEvent);
  }

  void heartbeat(int millis) {
    channel.send(new RouterEvent.Heartbeat(millis));
  }

  @Override
  public void writeBufferDrained(MessageChannel<RouterEvent, RouterPacket> channel) {
    if (pendingCloseError != null) {
      IOException error = pendingCloseError;
      pendingCloseError = null;
      doError(false, error);
      return;
    }
    if (joined != null && joined.session().isComplete()) {
      joined.session().startTimeout(this);
    }
  }

  boolean hasClientId(int id) {
    return joined != null && joined.clientId() == id;
  }

  private void doLogin(int protocolVersion, SessionID sessionId, SessionInfo sessionInfo, int clientId)
      throws IOException {
    if (this.joined != null) {
      throw new IOException("Client already logged in");
    }
    if (protocolVersion != RouterPacket.PROTOCOL_VERSION) {
      pendingCloseError =
          new IOException(
              "Unsupported router protocol version: "
                  + protocolVersion
                  + " (expected "
                  + RouterPacket.PROTOCOL_VERSION
                  + ")");
      channel.send(new RouterEvent.UnsupportedProtocolVersion(RouterPacket.PROTOCOL_VERSION, protocolVersion));
      return;
    }
    Session joinedSession;
    try {
      joinedSession = sessionManager.get(sessionId, sessionInfo, clientId);
    } catch (RuntimeException e) {
      throw new IOException(e.getMessage(), e);
    }
    this.joined = new JoinedSession(joinedSession, clientId);
    joinedSession.addPlayer(this);
    router.handshakeCompleted(this);
    logger.log(Level.INFO, "Player logged in: session = {0} client_id = {1}", new Object[] {joinedSession, clientId});
  }

  private void doChecksum(Session activeSession, int checksum) {
    activeSession.addChecksum(this, checksum);
  }

  private void doRelayGameStatePayload(JoinedSession active, SerdePayload payload) {
    int millis = active.session().getNextMillis();
    active.session().broadcast(new RouterEvent.ReceiveGameStatePayload(active.clientId(), millis, payload));
  }

  private void doRelayBroadcastPayload(JoinedSession active, SerdePayload payload) {
    active.session().broadcast(new RouterEvent.ReceivePeerPayload(active.clientId(), payload));
  }

  private void doRelayTargetPayload(JoinedSession active, int receiverClientId, SerdePayload payload) {
    RouterEvent.ReceivePeerPayload event = new RouterEvent.ReceivePeerPayload(active.clientId(), payload);
    active
        .session()
        .forEachPlayer(client -> {
          if (client.hasClientId(receiverClientId)) {
            client.channel.send(event);
          }
        });
  }

  @Override
  public void handle(MessageChannel<RouterEvent, RouterPacket> channel, RouterPacket packet) {
    if (pendingCloseError != null) {
      return;
    }
    try {
      JoinedSession active = this.joined;
      if (active == null) {
        if (packet
            instanceof RouterPacket.Login(int protocolVersion, SessionID sessionId, SessionInfo sessionInfo, int id)) {
          doLogin(protocolVersion, sessionId, sessionInfo, id);
        } else {
          throw new IOException("Expected Login packet before " + packet.getClass().getSimpleName());
        }
        return;
      }
      if (!(packet instanceof RouterPacket.Login) && !active.session().isComplete()) {
        throw new IOException("Session not yet started before " + packet.getClass().getSimpleName());
      }
      switch (packet) {
        case RouterPacket.Login _ -> throw new IOException("Duplicate Login packet");
        case RouterPacket.Checksum(int checksum) -> doChecksum(active.session(), checksum);
        case RouterPacket.RelayGameStatePayload(SerdePayload payload) -> doRelayGameStatePayload(active, payload);
        case RouterPacket.RelayBroadcastPayload(SerdePayload payload) -> doRelayBroadcastPayload(active, payload);
        case RouterPacket.RelayTargetPayload(int targetClientId, SerdePayload payload) ->
            doRelayTargetPayload(active, targetClientId, payload);
      }
    } catch (IOException e) {
      doError(false, e);
    }
  }

  @Override
  public void connected(MessageChannel<RouterEvent, RouterPacket> channel) {
    if (joined == null && pendingCloseError == null) {
      router.handshakeStarted(this);
    }
  }

  @Override
  public void error(MessageChannel<RouterEvent, RouterPacket> channel, IOException e) {
    doError(false, e);
  }

  @Override
  public void closed(MessageChannel<RouterEvent, RouterPacket> channel) {
    close(false);
    router.removeClient(this);
    logger.log(Level.INFO, "Client disconnected cleanly: {0}", this);
  }

  void close(boolean checksumError) {
    pendingCloseError = null;
    channel.close();
    JoinedSession active = this.joined;
    if (active != null) {
      this.joined = null;
      logger.log(Level.INFO, "Removing client: {0}", this);
      active.session().removePlayer(this);
      active.session().broadcast(new RouterEvent.PlayerDisconnected(active.clientId(), checksumError));
    }
  }

  void doError(boolean checksumError, Exception e) {
    close(checksumError);
    router.removeClient(this);
    logger.log(Level.INFO, "Client disconnected, reason: {0}", e);
  }

  private record JoinedSession(Session session, int clientId) {}
}
