package com.oddlabs.router;

import com.oddlabs.net.ConnectionListenerInterface;
import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SocketConnectionListener;
import com.oddlabs.net.TimeManager;
import com.oddlabs.net.TlsConfig;
import com.oddlabs.router.wire.RouterEvent;
import com.oddlabs.router.wire.RouterPacket;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Multiplexes client connections, manages game sessions, and routes lockstep messages.
public final class Router implements ConnectionListenerInterface, AutoCloseable {
  public static final int DEFAULT_PORT = 11221;
  public static final int DEFAULT_MAX_PRE_AUTH_CLIENTS = 128;
  public static final int DEFAULT_MAX_PRE_AUTH_PER_IP = 16;
  static final long HANDSHAKE_TIMEOUT_MILLIS = 2_000L;
  private static final long WARNING_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
  private static final SerdeMessageCodec<RouterEvent> EVENT_CODEC = new SerdeMessageCodec<>(RouterEvent.class);
  private static final SerdeMessageCodec<RouterPacket> PACKET_CODEC = new SerdeMessageCodec<>(RouterPacket.class);

  private final Logger logger;
  private final TimeManager timeManager;
  private final SessionManager manager;
  private final SocketConnectionListener listener;
  private final boolean useSelectorTls;
  private final @Nullable TlsConfig tlsConfig;
  private final int maxPreAuthClients;
  private final int maxPreAuthPerIp;
  private final Set<RouterSessionClient> clients = new LinkedHashSet<>();
  private final Map<RouterSessionClient, Long> handshakeDeadlines = new LinkedHashMap<>();
  private final Map<RouterSessionClient, InetAddress> preAuthClients = new HashMap<>();
  private final Map<InetAddress, Integer> preAuthByIp = new HashMap<>();
  private final AtomicLong lastPreAuthLimitWarningNanos = new AtomicLong(Long.MIN_VALUE);
  private final @Nullable RouterListener router_listener;
  private final int port;

  public Router(NetworkSelector network, Logger logger) {
    this(network, logger, DEFAULT_MAX_PRE_AUTH_CLIENTS, DEFAULT_MAX_PRE_AUTH_PER_IP);
  }

  public Router(NetworkSelector network, Logger logger, int maxPreAuthClients, int maxPreAuthPerIp) {
    this(network, null, DEFAULT_PORT, logger, null, true, null, maxPreAuthClients, maxPreAuthPerIp);
  }

  public Router(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      Logger logger,
      @Nullable RouterListener router_listener) {
    this(
        network,
        address,
        port,
        logger,
        router_listener,
        address == null || !address.isLoopbackAddress(),
        null,
        DEFAULT_MAX_PRE_AUTH_CLIENTS,
        DEFAULT_MAX_PRE_AUTH_PER_IP);
  }

  /// Creates a router using an explicit TLS policy; a null policy selects plaintext transport.
  public Router(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      Logger logger,
      @Nullable RouterListener router_listener,
      @Nullable TlsConfig tlsConfig) {
    this(
        network,
        address,
        port,
        logger,
        router_listener,
        tlsConfig,
        DEFAULT_MAX_PRE_AUTH_CLIENTS,
        DEFAULT_MAX_PRE_AUTH_PER_IP);
  }

  Router(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      Logger logger,
      @Nullable RouterListener router_listener,
      @Nullable TlsConfig tlsConfig,
      int maxPreAuthClients,
      int maxPreAuthPerIp) {
    this(network, address, port, logger, router_listener, false, tlsConfig, maxPreAuthClients, maxPreAuthPerIp);
  }

  private Router(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      Logger logger,
      @Nullable RouterListener router_listener,
      boolean useSelectorTls,
      @Nullable TlsConfig tlsConfig,
      int maxPreAuthClients,
      int maxPreAuthPerIp) {
    if (maxPreAuthClients < 1 || maxPreAuthPerIp < 1) {
      throw new IllegalArgumentException("Pre-authentication client limits must be positive");
    }
    this.timeManager = network.getTimeManager();
    this.manager = new SessionManager(timeManager, logger);
    this.logger = logger;
    this.router_listener = router_listener;
    this.useSelectorTls = useSelectorTls;
    this.tlsConfig = tlsConfig;
    this.maxPreAuthClients = maxPreAuthClients;
    this.maxPreAuthPerIp = maxPreAuthPerIp;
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

  int preAuthClientCount() {
    return preAuthClients.size();
  }

  @Override
  public void incomingConnection(SocketConnectionListener connection_listener, InetAddress remote_address) {
    if (preAuthClients.size() >= maxPreAuthClients || preAuthByIp.getOrDefault(remote_address, 0) >= maxPreAuthPerIp) {
      logPreAuthLimitWarning();
      listener.rejectConnection();
      return;
    }
    logger.log(Level.INFO, "Incoming connection from {0}", remote_address);
    if (useSelectorTls) {
      listener.acceptFramedConnection(EVENT_CODEC, PACKET_CODEC, ch -> createClientHandler(ch, remote_address));
    } else {
      listener.acceptFramedConnection(
          EVENT_CODEC, PACKET_CODEC, ch -> createClientHandler(ch, remote_address), tlsConfig);
    }
  }

  private void logPreAuthLimitWarning() {
    long now = System.nanoTime();
    long previous = lastPreAuthLimitWarningNanos.get();
    if ((previous == Long.MIN_VALUE || now - previous >= WARNING_INTERVAL_NANOS)
        && lastPreAuthLimitWarningNanos.compareAndSet(previous, now)) {
      logger.warning("Pre-authentication connection limit reached; rejecting connection");
    }
  }

  private RouterSessionClient createClientHandler(
      MessageChannel<RouterEvent, RouterPacket> channel, InetAddress remoteAddress) {
    RouterSessionClient client = new RouterSessionClient(manager, channel, logger, this);
    clients.add(client);
    preAuthClients.put(client, remoteAddress);
    preAuthByIp.merge(remoteAddress, 1, Integer::sum);
    return client;
  }

  void handshakeStarted(RouterSessionClient client) {
    if (clients.contains(client)) {
      handshakeDeadlines.put(client, timeManager.getMillis() + HANDSHAKE_TIMEOUT_MILLIS);
    }
  }

  void handshakeCompleted(RouterSessionClient client) {
    handshakeDeadlines.remove(client);
    releasePreAuthSlot(client);
  }

  static EncodedMessage<RouterEvent> encodeEvent(RouterEvent event) throws IOException {
    return EVENT_CODEC.encodeMessage(event);
  }

  void removeClient(RouterSessionClient client) {
    clients.remove(client);
    handshakeDeadlines.remove(client);
    releasePreAuthSlot(client);
  }

  private void releasePreAuthSlot(RouterSessionClient client) {
    InetAddress address = preAuthClients.remove(client);
    if (address == null) {
      return;
    }
    preAuthByIp.computeIfPresent(address, (_, count) -> count > 1 ? count - 1 : null);
  }

  @Override
  public void error(SocketConnectionListener conn_id, IOException e) {
    close();
    logger.log(Level.SEVERE, "Server socket failed: {0}", e);
    if (router_listener != null) router_listener.routerFailed(e);
  }

  @Override
  public void close() {
    listener.close();
    handshakeDeadlines.clear();
    preAuthClients.clear();
    preAuthByIp.clear();
    Iterator<RouterSessionClient> it = clients.iterator();
    while (it.hasNext()) {
      RouterSessionClient client = it.next();
      it.remove();
      client.close(false);
    }
  }
}
