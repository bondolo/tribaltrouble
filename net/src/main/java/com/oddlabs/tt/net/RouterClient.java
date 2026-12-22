package com.oddlabs.tt.net;

import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.router.Router;
import com.oddlabs.router.SessionID;
import com.oddlabs.router.SessionInfo;
import com.oddlabs.router.wire.RouterEvent;
import com.oddlabs.router.wire.RouterPacket;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.net.InetSocketAddress;

/// Client-side endpoint connecting a [PeerHub] to a lockstep [Router] over framed UTF-8 JSON.
final class RouterClient implements MessageChannelHandler<RouterPacket, RouterEvent> {
  private static final SerdeMessageCodec<RouterPacket> PACKET_CODEC = new SerdeMessageCodec<>(RouterPacket.class);
  private static final SerdeMessageCodec<RouterEvent> EVENT_CODEC = new SerdeMessageCodec<>(RouterEvent.class);

  private final MessageChannel<RouterPacket, RouterEvent> connection;
  private final RouterHandler routerHandler;

  RouterClient(NetworkSelector network, RouterHandler routerHandler, int port) {
    this.routerHandler = routerHandler;
    this.connection =
        new FramedConnection<>(
            network, new InetSocketAddress(Utils.getLoopbackAddress(), port), PACKET_CODEC, EVENT_CODEC, this, null);
  }

  RouterClient(NetworkSelector network, String address, RouterHandler routerHandler) {
    this(network, address, Router.DEFAULT_PORT, routerHandler);
  }

  RouterClient(NetworkSelector network, String address, int port, RouterHandler routerHandler) {
    this.routerHandler = routerHandler;
    this.connection = new FramedConnection<>(network, address, port, PACKET_CODEC, EVENT_CODEC, this);
  }

  void connect(SessionID sessionId, SessionInfo sessionInfo, int clientId) {
    send(new RouterPacket.Login(sessionId, sessionInfo, clientId));
  }

  void send(RouterPacket packet) {
    connection.send(packet);
  }

  @Override
  public void handle(MessageChannel<RouterPacket, RouterEvent> channel, RouterEvent event) {
    routerHandler.handleRouterEvent(event);
  }

  @Override
  public void error(MessageChannel<RouterPacket, RouterEvent> channel, IOException e) {
    routerHandler.routerFailed(e);
  }

  @Override
  public void closed(MessageChannel<RouterPacket, RouterEvent> channel) {
    routerHandler.routerClosed();
  }

  void close() {
    connection.close();
  }
}
