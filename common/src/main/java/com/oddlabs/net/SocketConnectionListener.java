package com.oddlabs.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// TCP server socket listener accepting framed connections on a virtual accept thread.
public final class SocketConnectionListener implements AutoCloseable {
  private static final Logger logger = Logger.getLogger(SocketConnectionListener.class.getSimpleName());

  private final NetworkSelector network;
  private final ConnectionListenerInterface listener_interface;
  private final @Nullable ServerSocket serverSocket;
  private final Deque<Socket> incoming_connections = new ArrayDeque<>();
  private final Object incomingLock = new Object();
  private volatile boolean closed;

  public SocketConnectionListener(
      NetworkSelector network, InetSocketAddress address, ConnectionListenerInterface connection_listener_interface) {
    this.network = network;
    this.listener_interface = connection_listener_interface;
    ServerSocket bound = null;
    try {
      bound = createServerSocket(address);
    } catch (IOException e) {
      this.serverSocket = null;
      error(e);
      return;
    }
    this.serverSocket = bound;
    network.registerResource(this);
    ServerSocket acceptSocket = bound;
    Thread.ofVirtual().name("tt-accept-" + acceptSocket.getLocalPort()).start(() -> acceptLoop(acceptSocket));
  }

  public SocketConnectionListener(
      NetworkSelector network,
      @Nullable InetAddress ip,
      int port,
      ConnectionListenerInterface connection_listener_interface) {
    this(network, new InetSocketAddress(ip, port), connection_listener_interface);
  }

  private static ServerSocket createServerSocket(InetSocketAddress address) throws IOException {
    ServerSocket socket = new ServerSocket();
    try {
      socket.setReuseAddress(true);
      socket.bind(address);
      return socket;
    } catch (IOException ioe) {
      closeQuietly(socket);
      throw ioe;
    }
  }

  public int getPort() {
    return serverSocket != null ? serverSocket.getLocalPort() : -1;
  }

  private void acceptLoop(ServerSocket socket) {
    while (!closed) {
      try {
        Socket clientSocket = socket.accept();
        try {
          FramedConnection.configureSocket(clientSocket);
        } catch (IOException e) {
          closeQuietly(clientSocket);
          logger.log(Level.WARNING, "Failed to configure accepted socket", e);
          continue;
        }
        boolean notify;
        synchronized (incomingLock) {
          if (closed) {
            closeQuietly(clientSocket);
            return;
          }
          incoming_connections.addLast(clientSocket);
          notify = incoming_connections.size() == 1;
        }
        if (notify && !network.execute(this::notifyIncomingConnection)) {
          close();
          return;
        }
      } catch (IOException e) {
        if (!closed) {
          network.execute(() -> error(e));
        }
        return;
      }
    }
  }

  private void error(IOException e) {
    close();
    listener_interface.error(this, e);
  }

  private void incoming(InetAddress remote_address) {
    listener_interface.incomingConnection(this, remote_address);
  }

  private void notifyIncomingConnection() {
    Socket socket;
    synchronized (incomingLock) {
      if (closed) {
        return;
      }
      socket = incoming_connections.peekFirst();
    }
    if (socket == null) {
      return;
    }
    InetAddress remote_inet_address =
        socket.getRemoteSocketAddress() instanceof InetSocketAddress remote_address
            ? remote_address.getAddress()
            : socket.getInetAddress();
    incoming(remote_inet_address);
  }

  private Socket getNextConnection() {
    Socket socket;
    boolean hasMore;
    synchronized (incomingLock) {
      socket = incoming_connections.removeFirst();
      hasMore = !incoming_connections.isEmpty();
    }
    if (hasMore) {
      notifyIncomingConnection();
    }
    return socket;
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
    Socket socket = getNextConnection();
    return new FramedConnection<>(network, socket, outCodec, inCodec, handlerFactory, tlsConfig);
  }

  public void rejectConnection() {
    Socket socket = getNextConnection();
    closeQuietly(socket);
  }

  @Override
  public void close() {
    List<Socket> pending;
    synchronized (incomingLock) {
      if (closed) {
        return;
      }
      closed = true;
      pending = new ArrayList<>(incoming_connections);
      incoming_connections.clear();
    }
    network.unregisterResource(this);
    if (serverSocket != null) {
      closeQuietly(serverSocket);
    }
    for (Socket socket : pending) {
      closeQuietly(socket);
    }
  }

  private static void closeQuietly(Socket socket) {
    try {
      socket.close();
    } catch (IOException e) {
      logger.log(Level.WARNING, "Failed to close socket", e);
    }
  }

  private static void closeQuietly(ServerSocket socket) {
    try {
      socket.close();
    } catch (IOException e) {
      logger.log(Level.WARNING, "Error while closing listener", e);
    }
  }
}
