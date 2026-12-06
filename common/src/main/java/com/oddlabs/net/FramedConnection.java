package com.oddlabs.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.Nullable;

/// Blocking TCP [MessageChannel] driven by virtual threads, framing typed messages as `[uint32_be length][payload]`
/// after an 8-byte transport and codec preamble, optionally protected by TLS 1.3. A zero-length frame (`length == 0`)
/// serves as a heartbeat. All [MessageChannelHandler] callbacks are marshalled onto the owning [NetworkSelector]
/// thread.
public final class FramedConnection<OUT, IN> implements MessageChannel<OUT, IN> {
  static final int PROTOCOL_MAGIC = 0x54546D66; // "TTmf"
  static final int FRAMING_VERSION = 1;
  static final int PREAMBLE_SIZE = Integer.BYTES + Byte.BYTES + Byte.BYTES + Short.BYTES;
  static final int MAX_FRAME_SIZE = 65_536;
  static final int CONNECT_TIMEOUT_MILLIS = (int) TimeUnit.SECONDS.toMillis(15);

  private static final int STREAM_BUFFER_SIZE = 16_384;
  private static final long MAX_OUTBOUND_BYTES = 4L * 1024 * 1024;
  private static final int MAX_INBOUND_FRAMES = 1_024;
  private static final byte[] HEARTBEAT_FRAME = new byte[0];
  private static final byte[] CLOSE_SENTINEL = new byte[0];

  private final NetworkSelector network;
  private final MessageCodec<OUT> outCodec;
  private final MessageCodec<IN> inCodec;
  private final @Nullable MessageChannelHandler<OUT, IN> handler;
  private final boolean tlsRequired;
  private final BlockingQueue<byte[]> outboundQueue = new LinkedBlockingQueue<>();
  private final AtomicLong queuedOutboundBytes = new AtomicLong();
  private final Semaphore inboundPermits = new Semaphore(MAX_INBOUND_FRAMES);
  private final AtomicBoolean closeRequested = new AtomicBoolean();
  private final AtomicBoolean errorNotified = new AtomicBoolean();
  private final Object socketLock = new Object();

  private @Nullable Socket rawSocket;
  private @Nullable Socket activeSocket;
  private @Nullable Thread ioThread;
  private @Nullable Thread writerThread;
  private volatile @Nullable InetAddress localAddress;
  private volatile boolean connectedFlag;
  private volatile boolean closed;
  private boolean unregistered;

  private FramedConnection(
      NetworkSelector network,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      boolean tlsRequired) {
    this.network = network;
    this.outCodec = outCodec;
    this.inCodec = inCodec;
    this.tlsRequired = tlsRequired;
    this.handler = handlerFactory.apply(this);
  }

  public FramedConnection(
      NetworkSelector network,
      String dnsName,
      int port,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this(network, outCodec, inCodec, _ -> handler, network.getTlsConfig() != null);
    TlsConfig tlsConfig = network.getTlsConfig();
    network.registerResource(this);
    startClientIo(() -> InetAddress.getByName(dnsName), dnsName, port, null, tlsConfig);
  }

  public FramedConnection(
      NetworkSelector network,
      SocketAddress address,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this(network, address, outCodec, inCodec, handler, network.getTlsConfig());
  }

  /// Creates a connection using an explicit TLS policy; a null policy selects plaintext transport.
  public FramedConnection(
      NetworkSelector network,
      SocketAddress address,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler,
      @Nullable TlsConfig tlsConfig) {
    this(network, outCodec, inCodec, _ -> handler, tlsConfig != null);
    String peerHost = null;
    int peerPort = -1;
    if (tlsConfig != null) {
      if (!(address instanceof InetSocketAddress inetAddress)) {
        throw new IllegalArgumentException("TLS connections require an InetSocketAddress");
      }
      peerHost = inetAddress.getHostString();
      peerPort = inetAddress.getPort();
    }
    network.registerResource(this);
    startClientIo(null, peerHost, peerPort, address, tlsConfig);
  }

  FramedConnection(
      NetworkSelector network,
      Socket acceptedSocket,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      @Nullable TlsConfig tlsConfig) {
    this(network, outCodec, inCodec, handlerFactory, tlsConfig != null);
    this.localAddress = acceptedSocket.getLocalAddress();
    synchronized (socketLock) {
      this.rawSocket = acceptedSocket;
      this.activeSocket = acceptedSocket;
    }
    network.registerResource(this);
    if (tlsConfig != null) {
      network.registerForTlsHandshake(this);
      startAcceptedTlsIo(acceptedSocket, tlsConfig);
    } else {
      notifyConnected();
      if (closeRequested.get() || closed) {
        closeQuietly(acceptedSocket);
        return;
      }
      startConnectedLoops(acceptedSocket);
    }
  }

  static <OUT, IN> FramedConnection<OUT, IN> unconnectedForTest(
      NetworkSelector network,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    return new FramedConnection<>(network, outCodec, inCodec, _ -> handler, false);
  }

  static <OUT, IN> FramedConnection<OUT, IN> withResolverForTest(
      NetworkSelector network,
      AddressResolver resolver,
      int port,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    FramedConnection<OUT, IN> connection = new FramedConnection<>(network, outCodec, inCodec, _ -> handler, false);
    network.registerResource(connection);
    connection.startClientIo(resolver, null, port, null, null);
    return connection;
  }

  static void writePreamble(ByteBuffer out, WireFormat format) {
    out.putInt(PROTOCOL_MAGIC);
    out.put((byte) FRAMING_VERSION);
    out.put((byte) format.codecId());
    out.putShort((short) format.version());
  }

  static void configureSocket(Socket socket) throws IOException {
    socket.setTcpNoDelay(true);
    socket.setKeepAlive(true);
  }

  boolean isClosed() {
    return closed;
  }

  void abortSocketForTest() {
    Socket socket;
    synchronized (socketLock) {
      socket = rawSocket != null ? rawSocket : activeSocket;
    }
    if (socket != null) {
      closeQuietly(socket);
    }
  }

  @Override
  public boolean isConnected() {
    return connectedFlag && !closeRequested.get() && !closed;
  }

  public @Nullable InetAddress getLocalAddress() {
    return localAddress;
  }

  @Override
  public void send(OUT message) {
    if (closeRequested.get() || closed) {
      return;
    }
    byte[] payload;
    try {
      payload = outCodec.encodeMessage(message).bytes();
    } catch (IOException e) {
      network.execute(() -> notifyError(e));
      return;
    }
    validatePayloadLength(payload.length);
    enqueueOutbound(payload);
  }

  @Override
  public void send(EncodedMessage<OUT> encoded) {
    if (closeRequested.get() || closed) {
      return;
    }
    byte[] payload = encoded.toByteArray();
    validatePayloadLength(payload.length);
    enqueueOutbound(payload);
  }

  void sendHeartbeat() {
    if (closeRequested.get() || closed || !connectedFlag) {
      return;
    }
    outboundQueue.offer(HEARTBEAT_FRAME);
  }

  void timeout() {
    notifyError(new IOException("Connection timed out"));
  }

  @Override
  public void close() {
    if (!closeRequested.compareAndSet(false, true)) {
      return;
    }
    connectedFlag = false;
    outboundQueue.clear();
    queuedOutboundBytes.set(0L);
    inboundPermits.release();
    boolean hasWriter;
    synchronized (socketLock) {
      hasWriter = writerThread != null;
    }
    if (hasWriter) {
      outboundQueue.offer(CLOSE_SENTINEL);
      if (!network.execute(
          () -> {
            if (!closed && !unregistered) {
              network.registerForCloseTimeout(this);
            }
          })) {
        abortSocketsAndThreads();
      }
    } else {
      forceCloseSockets();
      closed = true;
      network.execute(this::cleanupSelectorState);
    }
  }

  @FunctionalInterface
  interface AddressResolver {
    InetAddress resolve() throws IOException;
  }

  private void startClientIo(
      @Nullable AddressResolver resolver,
      @Nullable String peerHost,
      int peerPort,
      @Nullable SocketAddress directAddress,
      @Nullable TlsConfig tlsConfig) {
    Thread thread =
        Thread.ofVirtual()
            .name("tt-client-io")
            .unstarted(() -> {
              try {
                SocketAddress target =
                    directAddress != null ? directAddress : new InetSocketAddress(resolver.resolve(), peerPort);
                Socket raw = new Socket();
                synchronized (socketLock) {
                  if (closeRequested.get() || closed) {
                    closeQuietly(raw);
                    return;
                  }
                  this.rawSocket = raw;
                  this.activeSocket = raw;
                }
                raw.connect(target, CONNECT_TIMEOUT_MILLIS);
                configureSocket(raw);
                this.localAddress = raw.getLocalAddress();

                Socket transport = raw;
                if (tlsConfig != null && peerHost != null) {
                  SSLSocket ssl = tlsConfig.createClientSocket(raw, peerHost, peerPort);
                  synchronized (socketLock) {
                    if (closeRequested.get() || closed) {
                      closeQuietly(ssl);
                      return;
                    }
                    this.activeSocket = ssl;
                  }
                  network.execute(() -> {
                    if (!closeRequested.get() && !closed) {
                      network.registerForTlsHandshake(this);
                    }
                  });
                  ssl.setSoTimeout((int) NetworkSelector.TLS_HANDSHAKE_TIMEOUT_MILLIS);
                  ssl.startHandshake();
                  ssl.setSoTimeout(0);
                  transport = ssl;
                }

                if (closeRequested.get() || closed) {
                  closeQuietly(transport);
                  closed = true;
                  return;
                }

                startWriterThread(transport);
                network.execute(this::notifyConnected);
                readLoop(transport);
              } catch (IOException e) {
                if (!closeRequested.get() && !closed) {
                  network.execute(() -> notifyError(e));
                } else {
                  forceCloseSockets();
                  closed = true;
                }
              }
            });
    synchronized (socketLock) {
      if (closeRequested.get() || closed) {
        closed = true;
        return;
      }
      this.ioThread = thread;
    }
    thread.start();
  }

  private void startAcceptedTlsIo(Socket acceptedSocket, TlsConfig tlsConfig) {
    Thread thread =
        Thread.ofVirtual()
            .name("tt-server-tls-io")
            .unstarted(() -> {
              try {
                SSLSocket ssl = tlsConfig.createServerSocket(acceptedSocket);
                synchronized (socketLock) {
                  if (closeRequested.get() || closed) {
                    closeQuietly(ssl);
                    closed = true;
                    return;
                  }
                  this.activeSocket = ssl;
                }
                ssl.setSoTimeout((int) NetworkSelector.TLS_HANDSHAKE_TIMEOUT_MILLIS);
                ssl.startHandshake();
                ssl.setSoTimeout(0);

                if (closeRequested.get() || closed) {
                  closeQuietly(ssl);
                  closed = true;
                  return;
                }

                startWriterThread(ssl);
                network.execute(this::notifyConnected);
                readLoop(ssl);
              } catch (IOException e) {
                if (!closeRequested.get() && !closed) {
                  network.execute(() -> notifyError(e));
                } else {
                  forceCloseSockets();
                  closed = true;
                }
              }
            });
    synchronized (socketLock) {
      if (closeRequested.get() || closed) {
        closeQuietly(acceptedSocket);
        closed = true;
        return;
      }
      this.ioThread = thread;
    }
    thread.start();
  }

  private void startConnectedLoops(Socket socket) {
    startWriterThread(socket);
    Thread reader =
        Thread.ofVirtual()
            .name("tt-reader")
            .unstarted(() -> {
              try {
                readLoop(socket);
              } catch (IOException e) {
                if (!closeRequested.get() && !closed) {
                  network.execute(() -> notifyError(e));
                } else {
                  forceCloseSockets();
                  closed = true;
                }
              }
            });
    synchronized (socketLock) {
      if (closeRequested.get() || closed) {
        closeQuietly(socket);
        closed = true;
        return;
      }
      this.ioThread = reader;
    }
    reader.start();
  }

  private void startWriterThread(Socket socket) {
    Thread writer = Thread.ofVirtual().name("tt-writer").unstarted(() -> writeLoop(socket));
    synchronized (socketLock) {
      if (closeRequested.get() || closed) {
        closeQuietly(socket);
        closed = true;
        return;
      }
      this.writerThread = writer;
    }
    writer.start();
  }

  private void enqueueOutbound(byte[] payload) {
    long frameCost = (long) payload.length + Integer.BYTES;
    if (queuedOutboundBytes.addAndGet(frameCost) > MAX_OUTBOUND_BYTES) {
      queuedOutboundBytes.addAndGet(-frameCost);
      network.execute(() -> notifyError(new IOException("Outbound send queue overflow")));
      return;
    }
    outboundQueue.offer(payload);
  }

  private static void validatePayloadLength(int length) {
    if (length <= 0 || length > MAX_FRAME_SIZE) {
      throw new IllegalArgumentException("Invalid encoded frame length: " + length);
    }
  }

  private void writeLoop(Socket socket) {
    try {
      DataOutputStream out =
          new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), STREAM_BUFFER_SIZE));
      out.writeInt(PROTOCOL_MAGIC);
      out.writeByte(FRAMING_VERSION);
      WireFormat format = outCodec.format();
      out.writeByte(format.codecId());
      out.writeShort(format.version());
      if (outboundQueue.isEmpty()) {
        out.flush();
      }

      boolean closeAfterExit = false;
      while (true) {
        byte[] first = outboundQueue.take();
        if (first == CLOSE_SENTINEL) {
          closeAfterExit = true;
          break;
        }
        boolean wroteAppFrame = writeSingleFrame(out, first);
        while (true) {
          byte[] next = outboundQueue.poll();
          if (next == null) {
            break;
          }
          if (next == CLOSE_SENTINEL) {
            closeAfterExit = true;
            break;
          }
          wroteAppFrame |= writeSingleFrame(out, next);
        }
        if (closeAfterExit) {
          break;
        }
        out.flush();
        if (wroteAppFrame && outboundQueue.isEmpty() && !closeRequested.get() && !closed) {
          network.execute(this::notifyWriteBufferDrained);
        }
      }
      if (closeAfterExit) {
        closeQuietly(socket);
        forceCloseSockets();
        closed = true;
        Thread reader;
        synchronized (socketLock) {
          reader = ioThread;
        }
        if (reader != null) {
          reader.interrupt();
        }
        network.execute(this::cleanupSelectorState);
      }
    } catch (IOException e) {
      if (!closeRequested.get() && !closed) {
        network.execute(() -> notifyError(e));
      } else {
        forceCloseSockets();
        closed = true;
        network.execute(this::cleanupSelectorState);
      }
    } catch (InterruptedException _) {
      forceCloseSockets();
      closed = true;
      network.execute(this::cleanupSelectorState);
    }
  }

  private boolean writeSingleFrame(DataOutputStream out, byte[] frame) throws IOException {
    if (frame == HEARTBEAT_FRAME) {
      out.writeInt(0);
      return false;
    }
    queuedOutboundBytes.addAndGet(-((long) frame.length + Integer.BYTES));
    out.writeInt(frame.length);
    out.write(frame);
    return true;
  }

  private void readLoop(Socket socket) throws IOException {
    InputStream in = new BufferedInputStream(socket.getInputStream(), STREAM_BUFFER_SIZE);
    byte[] header = new byte[PREAMBLE_SIZE];
    if (!readFrameHeaderOrCleanEof(in, header, PREAMBLE_SIZE, "preamble")) {
      onPeerCleanClose(socket);
      return;
    }
    validateInboundPreamble(ByteBuffer.wrap(header));

    while (!closeRequested.get() && !closed) {
      if (!readFrameHeaderOrCleanEof(in, header, Integer.BYTES, "frame header")) {
        onPeerCleanClose(socket);
        return;
      }
      int frameLength = ByteBuffer.wrap(header, 0, Integer.BYTES).getInt();
      if (frameLength < 0 || frameLength > MAX_FRAME_SIZE) {
        throw new IOException("Invalid frame length: " + frameLength);
      }
      if (frameLength == 0) {
        network.execute(() -> network.resetHeartbeatTimeout(this));
        continue;
      }
      byte[] payload = new byte[frameLength];
      readFully(in, payload, frameLength, "frame payload");
      try {
        inboundPermits.acquire();
      } catch (InterruptedException _) {
        return;
      }
      if (closeRequested.get() || closed || !network.execute(() -> deliverInboundPayload(payload))) {
        inboundPermits.release();
        return;
      }
    }
  }

  private boolean readFrameHeaderOrCleanEof(InputStream in, byte[] target, int length, String partName)
      throws IOException {
    int firstByte = in.read();
    if (firstByte == -1) {
      if (tlsRequired) {
        return false;
      }
      throw new IOException("Channel closed");
    }
    target[0] = (byte) firstByte;
    int offset = 1;
    while (offset < length) {
      int bytesRead = in.read(target, offset, length - offset);
      if (bytesRead == -1) {
        throw new EOFException("Truncated " + partName);
      }
      offset += bytesRead;
    }
    return true;
  }

  private static void readFully(InputStream in, byte[] target, int length, String partName) throws IOException {
    int offset = 0;
    while (offset < length) {
      int bytesRead = in.read(target, offset, length - offset);
      if (bytesRead == -1) {
        throw new EOFException("Truncated " + partName);
      }
      offset += bytesRead;
    }
  }

  private void validateInboundPreamble(ByteBuffer preamble) throws IOException {
    int magic = preamble.getInt();
    if (magic != PROTOCOL_MAGIC) {
      throw new IOException("Invalid transport magic: 0x" + Integer.toHexString(magic));
    }
    int framingVersion = Byte.toUnsignedInt(preamble.get());
    if (framingVersion != FRAMING_VERSION) {
      throw new IOException("Unsupported framing version: " + framingVersion + " (expected " + FRAMING_VERSION + ")");
    }
    int codecId = Byte.toUnsignedInt(preamble.get());
    int codecVersion = Short.toUnsignedInt(preamble.getShort());
    WireFormat expected = inCodec.format();
    if (codecId != expected.codecId() || codecVersion != expected.version()) {
      throw new IOException(
          "Incompatible wire format: codec="
              + codecId
              + " v"
              + codecVersion
              + " (expected codec="
              + expected.codecId()
              + " v"
              + expected.version()
              + ")");
    }
  }

  private void deliverInboundPayload(byte[] payload) {
    try {
      if (closeRequested.get() || closed) {
        return;
      }
      network.resetHeartbeatTimeout(this);
      IN message;
      try {
        message = inCodec.decode(ByteBuffer.wrap(payload));
      } catch (IOException e) {
        notifyError(e);
        return;
      }
      if (handler != null) {
        handler.handle(this, message);
      }
    } finally {
      inboundPermits.release();
    }
  }

  private void onPeerCleanClose(Socket socket) {
    if (closeRequested.get() || closed) {
      closeQuietly(socket);
      closed = true;
      return;
    }
    closeQuietly(socket);
    network.execute(this::notifyPeerClosed);
  }

  private void notifyPeerClosed() {
    boolean notifyHandler = !closeRequested.get() && !closed;
    forceClose();
    if (notifyHandler && handler != null) {
      handler.closed(this);
    }
  }

  private void notifyWriteBufferDrained() {
    if (!closeRequested.get() && !closed && outboundQueue.isEmpty() && handler != null) {
      handler.writeBufferDrained(this);
    }
  }

  private void notifyConnected() {
    if (!closeRequested.get() && !closed && !connectedFlag) {
      connectedFlag = true;
      network.registerForHeartbeat(this);
      if (handler != null) {
        handler.connected(this);
      }
    }
  }

  private void notifyError(IOException e) {
    if (closed || !errorNotified.compareAndSet(false, true)) {
      return;
    }
    boolean notifyHandler = !closeRequested.get();
    forceClose();
    if (notifyHandler && handler != null) {
      handler.error(this, e);
    }
  }

  private void cleanupSelectorState() {
    if (!unregistered) {
      unregistered = true;
      network.unregisterForHeartbeat(this);
      network.unregisterResource(this);
    }
  }

  void forceClose() {
    cleanupSelectorState();
    abortSocketsAndThreads();
  }

  private void abortSocketsAndThreads() {
    closeRequested.set(true);
    closed = true;
    connectedFlag = false;
    outboundQueue.clear();
    queuedOutboundBytes.set(0L);
    inboundPermits.release();
    Thread reader;
    Thread writer;
    synchronized (socketLock) {
      reader = ioThread;
      writer = writerThread;
    }
    if (writer != null) {
      writer.interrupt();
    }
    if (reader != null) {
      reader.interrupt();
    }
    forceCloseSockets();
  }

  private void forceCloseSockets() {
    Socket active;
    Socket raw;
    synchronized (socketLock) {
      active = activeSocket;
      raw = rawSocket;
      activeSocket = null;
      rawSocket = null;
    }
    if (raw != null) {
      closeQuietly(raw);
    }
    if (active != null && active != raw) {
      closeQuietly(active);
    }
  }

  private static void closeQuietly(Socket socket) {
    try {
      socket.close();
    } catch (IOException _) {
      // Ignore close errors during shutdown.
    }
  }
}
