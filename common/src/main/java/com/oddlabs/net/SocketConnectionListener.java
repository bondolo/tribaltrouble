package com.oddlabs.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// NIO TCP server socket listener accepting framed connections.
public final class SocketConnectionListener implements Handler, AutoCloseable {
  private static final Logger logger = Logger.getLogger(SocketConnectionListener.class.getSimpleName());

  private final NetworkSelector network;
  private final ConnectionListenerInterface listener_interface;
  private @Nullable SelectionKey key;

  private final Deque<SocketChannel> incoming_connections = new ArrayDeque<>();

  private static SelectionKey createServerSocket(NetworkSelector network, InetSocketAddress address)
      throws IOException {
    ServerSocketChannel server_channel = ServerSocketChannel.open();
    try {
      server_channel.configureBlocking(false);
      server_channel.socket().setReuseAddress(true);
      server_channel.socket().bind(address);
      return server_channel.register(network.getSelector(), SelectionKey.OP_ACCEPT);
    } catch (IOException ioe) {
      server_channel.close();
      throw ioe;
    }
  }

  public SocketConnectionListener(
      NetworkSelector network, InetSocketAddress address, ConnectionListenerInterface connection_listener_interface) {
    this.network = network;
    this.listener_interface = connection_listener_interface;
    IOException exception;
    try {
      if (!network.getDeterministic().isPlayback()) {
        key = createServerSocket(network, address);
      }
      exception = null;
    } catch (IOException e) {
      exception = e;
    }
    if (network.getDeterministic().log(exception != null)) error(network.getDeterministic().log(exception));
    else network.attachToKey(key, this);
  }

  public SocketConnectionListener(
      NetworkSelector network,
      @Nullable InetAddress ip,
      int port,
      ConnectionListenerInterface connection_listener_interface) {
    this(network, new InetSocketAddress(ip, port), connection_listener_interface);
  }

  public int getPort() {
    return network
        .getDeterministic()
        .log(key != null ? ((ServerSocketChannel) key.channel()).socket().getLocalPort() : -1);
  }

  @Override
  public void handle() throws IOException {
    IOException exception = null;
    SocketChannel channel = null;
    if (!network.getDeterministic().isPlayback()) {
      ServerSocketChannel server_channel = (ServerSocketChannel) key.channel();
      channel = server_channel.accept();
      try {
        FramedConnection.configureChannel(channel);
      } catch (IOException e) {
        try {
          channel.close();
        } catch (IOException e2) {
          logger.log(Level.WARNING, "Failed to close channel after connection error", e2);
        }
        exception = e;
      }
    }
    if (network.getDeterministic().log(exception != null)) throw network.getDeterministic().log(exception);
    incoming_connections.add(channel);
    notifyIncomingConnection();
  }

  public void error(IOException e) {
    close();
    listener_interface.error(this, e);
  }

  public void incoming(InetAddress remote_address) {
    listener_interface.incomingConnection(this, remote_address);
  }

  private void notifyIncomingConnection() {
    InetAddress remote_inet_address = null;
    if (!network.getDeterministic().isPlayback()) {
      SocketChannel channel = incoming_connections.getFirst();
      if (channel.socket().getRemoteSocketAddress() instanceof InetSocketAddress remote_address) {
        remote_inet_address = remote_address.getAddress();
      }
    }
    incoming(network.getDeterministic().log(remote_inet_address));
  }

  private SocketChannel removeNextChannel() {
    return incoming_connections.removeFirst();
  }

  private SocketChannel getNextConnection() {
    SocketChannel channel = removeNextChannel();
    if (!incoming_connections.isEmpty()) notifyIncomingConnection();
    return channel;
  }

  public <OUT, IN> MessageChannel<OUT, IN> acceptFramedConnection(
      MessageCodec<OUT> outCodec, MessageCodec<IN> inCodec, @Nullable MessageChannelHandler<OUT, IN> handler) {
    return acceptFramedConnection(outCodec, inCodec, _ -> handler);
  }

  /// Accepts a framed connection using an explicit TLS policy; a null policy selects plaintext transport.
  public <OUT, IN> MessageChannel<OUT, IN> acceptFramedConnection(
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler,
      @Nullable TlsConfig tlsConfig) {
    return acceptFramedConnection(outCodec, inCodec, _ -> handler, tlsConfig);
  }

  public <OUT, IN> MessageChannel<OUT, IN> acceptFramedConnection(
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    return acceptFramedConnection(outCodec, inCodec, handlerFactory, network.getTlsConfig());
  }

  public <OUT, IN> MessageChannel<OUT, IN> acceptFramedConnection(
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      @Nullable TlsConfig tlsConfig) {
    SelectionKey socketKey = null;
    if (!network.getDeterministic().isPlayback()) {
      try {
        SocketChannel channel = getNextConnection();
        socketKey = channel.register(network.getSelector(), SelectionKey.OP_READ);
      } catch (ClosedChannelException e) {
        return FramedConnection.failed(network, outCodec, inCodec, handlerFactory, e);
      }
    }
    return new FramedConnection<>(network, socketKey, outCodec, inCodec, handlerFactory, tlsConfig);
  }

  public void rejectConnection() {
    try {
      SocketChannel channel = getNextConnection();
      if (!network.getDeterministic().isPlayback()) channel.close();
    } catch (IOException e) {
      logger.log(Level.WARNING, "Error while rejecting connection", e);
    }
  }

  @Override
  public void close() {
    if (key != null && key.isValid()) {
      try {
        key.channel().close();
        while (!incoming_connections.isEmpty()) removeNextChannel().close();
      } catch (IOException e) {
        logger.log(Level.WARNING, "Error while closing listener", e);
      }
    }
    if (network.getDeterministic().log(key != null)) network.cancelKey(key);
  }

  @Override
  public void handleError(IOException e) throws IOException {
    error(e);
  }
}
