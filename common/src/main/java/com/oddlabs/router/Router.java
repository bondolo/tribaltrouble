package com.oddlabs.router;

import com.oddlabs.net.ConnectionListener;
import com.oddlabs.net.ConnectionListenerInterface;
import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SocketConnectionListener;
import com.oddlabs.net.TimeManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Multiplexes client connections, manages game sessions, and routes lockstep messages.
public final class Router implements ConnectionListenerInterface<InetAddress>, AutoCloseable {
  public static final int DEFAULT_PORT = 11221;
  static final long HANDSHAKE_TIMEOUT_MILLIS = 2_000L;
  private static final SerdeMessageCodec<RouterEvent> EVENT_CODEC = new SerdeMessageCodec<>(RouterEvent.class);
  private static final SerdeMessageCodec<RouterPacket> PACKET_CODEC = new SerdeMessageCodec<>(RouterPacket.class);

  private final Logger logger;
  private final TimeManager timeManager;
  private final SessionManager manager;
  private final SocketConnectionListener listener;
  private final Set<RouterSessionClient> clients = new LinkedHashSet<>();
  private final Map<RouterSessionClient, Long> handshakeDeadlines = new LinkedHashMap<>();
  private final @Nullable RouterListener router_listener;
  private final int port;

  public Router(NetworkSelector network, Logger logger) {
    this(network, null, DEFAULT_PORT, logger, null);
  }

  public Router(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      Logger logger,
      @Nullable RouterListener router_listener) {
    this.timeManager = network.getTimeManager();
    this.manager = new SessionManager(timeManager, logger);
    this.logger = logger;
    this.router_listener = router_listener;
    this.listener = new SocketConnectionListener(network, new InetSocketAddress(address, port), this);
    this.port = this.listener.getPort();
  }

  public int getPort() {
    return port;
  }

  public long getNextTimeout() {
    long sessionTimeout = manager.getNextTimeout();
    if (handshakeDeadlines.isEmpty()) {
      return sessionTimeout;
    }
    long earliestDeadline = handshakeDeadlines.values().iterator().next();
    long handshakeTimeout = Math.max(1, earliestDeadline - timeManager.getMillis());
    return sessionTimeout == 0 ? handshakeTimeout : Math.min(sessionTimeout, handshakeTimeout);
  }

  public void process() {
    expireHandshakes();
    manager.process();
  }

  private void expireHandshakes() {
    if (handshakeDeadlines.isEmpty()) {
      return;
    }
    long now = timeManager.getMillis();
    List<RouterSessionClient> expired = null;
    for (var entry : handshakeDeadlines.entrySet()) {
      if (now < entry.getValue()) {
        break;
      }
      if (expired == null) {
        expired = new ArrayList<>();
      }
      expired.add(entry.getKey());
    }
    if (expired != null) {
      for (RouterSessionClient client : expired) {
        client.doError(false, new IOException("Router handshake timed out"));
      }
    }
  }

  @Override
  public void incomingConnection(ConnectionListener connection_listener, InetAddress remote_address) {
    logger.log(Level.INFO, "Incoming connection from {0}", remote_address);
    listener.acceptFramedConnection(
        EVENT_CODEC,
        PACKET_CODEC,
        channel -> {
          RouterSessionClient client = new RouterSessionClient(manager, channel, logger, this);
          clients.add(client);
          handshakeDeadlines.put(client, timeManager.getMillis() + HANDSHAKE_TIMEOUT_MILLIS);
          return client;
        });
  }

  void handshakeCompleted(RouterSessionClient client) {
    handshakeDeadlines.remove(client);
  }

  static EncodedMessage<RouterEvent> encodeEvent(RouterEvent event) {
    try {
      return EVENT_CODEC.encodeMessage(event);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to encode RouterEvent", e);
    }
  }

  void removeClient(RouterSessionClient client) {
    clients.remove(client);
    handshakeDeadlines.remove(client);
  }

  @Override
  public void error(ConnectionListener conn_id, IOException e) {
    close();
    logger.log(Level.SEVERE, "Server socket failed: {0}", e);
    if (router_listener != null) router_listener.routerFailed(e);
  }

  @Override
  public void close() {
    listener.close();
    handshakeDeadlines.clear();
    Iterator<RouterSessionClient> it = clients.iterator();
    while (it.hasNext()) {
      RouterSessionClient client = it.next();
      it.remove();
      client.close(false);
    }
  }
}
