package com.oddlabs.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.Nullable;

/// Non-blocking TCP [MessageChannel] framing typed messages as `[uint32_be length][payload]` after an 8-byte transport
/// and codec preamble, optionally protected by TLS 1.3. A zero-length frame (`length == 0`) serves as a heartbeat.
/// Calls to send, close, and connect outside the selector loop are dispatched onto the selector thread.
public final class FramedConnection<OUT, IN> implements MessageChannel<OUT, IN>, Handler, Connectable {
  static final int PROTOCOL_MAGIC = 0x54546D66; // "TTmf"
  static final int FRAMING_VERSION = 1;
  static final int PREAMBLE_SIZE = Integer.BYTES + Byte.BYTES + Byte.BYTES + Short.BYTES;
  static final int MAX_FRAME_SIZE = 65_536;
  private static final int INITIAL_BUFFER_SIZE = 4_096;
  private static final int HEADER_SIZE = Integer.BYTES;
  private static final int BUFFER_SIZE = MAX_FRAME_SIZE + HEADER_SIZE;
  private static final byte[] EMPTY_PAYLOAD = new byte[0];
  private static final ByteBuffer EMPTY_BUFFER = ByteBuffer.allocate(0).asReadOnlyBuffer();
  private static final int TLS_ENCRYPTED_INPUT_BUFFER_MULTIPLIER = 2;

  private final NetworkSelector network;
  private final MessageCodec<OUT> outCodec;
  private final MessageCodec<IN> inCodec;
  private final @Nullable MessageChannelHandler<OUT, IN> handler;
  private final Deque<byte[]> sendBacklog = new ArrayDeque<>();
  private final AtomicBoolean closeRequested = new AtomicBoolean();
  private final boolean tlsRequired;
  private final @Nullable SSLEngine tlsEngine;

  private ByteBuffer readBuffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_SIZE);
  private ByteBuffer writeBuffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_SIZE);
  private ByteBuffer tlsEncryptedInput = EMPTY_BUFFER;
  private ByteBuffer tlsEncryptedOutput = EMPTY_BUFFER;
  private @Nullable SelectionKey key;
  private volatile @Nullable InetAddress localAddress;
  private int maxTlsReadBufferSize = BUFFER_SIZE;
  private boolean tlsHandshakeStarted;
  private boolean tlsHandshakeComplete;
  private volatile boolean connectedFlag;
  private boolean preambleReceived;
  private boolean writing;
  private boolean closing;
  private boolean closed;
  private boolean tlsCloseNotifyGenerated;
  private boolean tlsPeerCloseNotifyReceived;

  private FramedConnection(
      NetworkSelector network,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      @Nullable SSLEngine tlsEngine) {
    this.network = network;
    this.outCodec = outCodec;
    this.inCodec = inCodec;
    this.tlsEngine = tlsEngine;
    this.tlsRequired = tlsEngine != null;
    if (tlsEngine != null) {
      updateTlsSessionLimits(tlsEngine);
      tlsEncryptedOutput = ByteBuffer.allocate(tlsEngine.getSession().getPacketBufferSize());
      tlsEncryptedOutput.limit(0);
    }
    writePreamble(writeBuffer, outCodec.format());
    this.writing = true;
    this.handler = handlerFactory.apply(this);
  }

  public FramedConnection(
      NetworkSelector network,
      String dnsName,
      int port,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this(network, outCodec, inCodec, _ -> handler, createClientEngine(network, dnsName, port));
    network.asyncConnect(dnsName, port, this);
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
    this(network, outCodec, inCodec, _ -> handler, createClientEngine(tlsConfig, address));
    connect(address);
  }

  FramedConnection(
      NetworkSelector network,
      @Nullable SelectionKey key,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    this(network, key, outCodec, inCodec, handlerFactory, network.getTlsConfig());
  }

  FramedConnection(
      NetworkSelector network,
      @Nullable SelectionKey key,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      @Nullable TlsConfig tlsConfig) {
    this(network, outCodec, inCodec, handlerFactory, createServerEngine(tlsConfig));
    setKey(key);
    if (tlsRequired) {
      try {
        startTlsHandshake();
      } catch (IOException e) {
        notifyError(e);
      }
    } else {
      notifyConnected();
    }
  }

  FramedConnection(
      NetworkSelector network,
      @Nullable SelectionKey key,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this(network, key, outCodec, inCodec, _ -> handler);
  }

  static <OUT, IN> FramedConnection<OUT, IN> failed(
      NetworkSelector network,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory,
      IOException error) {
    FramedConnection<OUT, IN> connection = new FramedConnection<>(network, outCodec, inCodec, handlerFactory, null);
    connection.notifyError(error);
    return connection;
  }

  static void writePreamble(ByteBuffer out, WireFormat format) {
    out.putInt(PROTOCOL_MAGIC);
    out.put((byte) FRAMING_VERSION);
    out.put((byte) format.codecId());
    out.putShort((short) format.version());
  }

  static void configureChannel(SocketChannel channel) throws IOException {
    channel.configureBlocking(false);
    channel.socket().setTcpNoDelay(true);
    channel.socket().setKeepAlive(true);
  }

  private static @Nullable SSLEngine createClientEngine(NetworkSelector network, String peerHost, int peerPort) {
    TlsConfig tlsConfig = network.getTlsConfig();
    return tlsConfig == null ? null : tlsConfig.createClientEngine(peerHost, peerPort);
  }

  private static @Nullable SSLEngine createClientEngine(@Nullable TlsConfig tlsConfig, SocketAddress address) {
    if (tlsConfig == null) {
      return null;
    }
    if (!(address instanceof InetSocketAddress inetAddress)) {
      throw new IllegalArgumentException("TLS connections require an InetSocketAddress");
    }
    return tlsConfig.createClientEngine(inetAddress.getHostString(), inetAddress.getPort());
  }

  private static @Nullable SSLEngine createServerEngine(@Nullable TlsConfig tlsConfig) {
    return tlsConfig == null ? null : tlsConfig.createServerEngine();
  }

  private void updateTlsSessionLimits(SSLEngine engine) {
    maxTlsReadBufferSize = BUFFER_SIZE + engine.getSession().getApplicationBufferSize();
    int minEncryptedInput = engine.getSession().getPacketBufferSize() * TLS_ENCRYPTED_INPUT_BUFFER_MULTIPLIER;
    if (tlsEncryptedInput.capacity() < minEncryptedInput) {
      ByteBuffer grown = ByteBuffer.allocate(minEncryptedInput);
      grown.put(tlsEncryptedInput);
      grown.flip();
      tlsEncryptedInput = grown;
    }
  }

  private void beginTlsHandshake() throws IOException {
    SSLEngine engine = tlsEngine;
    if (engine == null) {
      throw new IOException("TLS is not configured");
    }
    engine.beginHandshake();
    updateTlsInterestOps();
  }

  private void startTlsHandshake() throws IOException {
    tlsHandshakeStarted = true;
    network.registerForTlsHandshake(this);
    if (!network.getDeterministic().isPlayback()) {
      beginTlsHandshake();
    }
  }

  private void updateTlsInterestOps() {
    if (network.getDeterministic().isPlayback() || key == null || !key.isValid()) {
      return;
    }
    if (closing) {
      boolean needsCloseWrite = tlsEncryptedOutput.hasRemaining() || !tlsCloseNotifyGenerated;
      int interestOps = needsCloseWrite ? SelectionKey.OP_WRITE : tlsPeerCloseNotifyReceived ? 0 : SelectionKey.OP_READ;
      key.interestOps(interestOps);
      return;
    }
    int interestOps = SelectionKey.OP_READ;
    SSLEngine engine = tlsEngine;
    boolean needsHandshakeWrite =
        tlsRequired
            && !tlsHandshakeComplete
            && (tlsEncryptedOutput.hasRemaining()
                || (engine != null && engine.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_WRAP));
    boolean canWriteApplicationData = !tlsRequired || tlsHandshakeComplete;
    if (needsHandshakeWrite || (canWriteApplicationData && (tlsEncryptedOutput.hasRemaining() || writing))) {
      interestOps |= SelectionKey.OP_WRITE;
    }
    key.interestOps(interestOps);
  }

  private boolean driveTlsHandshake(SocketChannel channel) throws IOException {
    SSLEngine engine = tlsEngine;
    if (engine == null) {
      return false;
    }
    while (true) {
      if (!flushTlsOutput(channel)) {
        updateTlsInterestOps();
        return false;
      }
      switch (engine.getHandshakeStatus()) {
        case NEED_TASK -> runDelegatedTasks(engine);
        case NEED_WRAP -> wrapTlsIntoOutput(engine, EMPTY_BUFFER, "TLS handshake wrap", false);
        case NEED_UNWRAP_AGAIN -> {
          SSLEngineResult result = engine.unwrap(EMPTY_BUFFER, readBuffer);
          if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
            int newCapacity =
                Math.min(maxTlsReadBufferSize, readBuffer.capacity() + engine.getSession().getApplicationBufferSize());
            if (newCapacity == readBuffer.capacity()) {
              throw new SSLException("TLS handshake data exceeds the frame buffer limit");
            }
            growTlsReadBuffer(newCapacity);
          } else {
            ensureTlsResultSucceeded(result, "TLS handshake unwrap");
          }
        }
        case NEED_UNWRAP -> {
          if (!tlsEncryptedInput.hasRemaining()) {
            int bytesRead = readTlsNetwork(channel);
            if (bytesRead == 0) {
              updateTlsInterestOps();
              return false;
            }
            if (bytesRead < 0) {
              throw new IOException("Channel closed during TLS handshake");
            }
          }
          SSLEngineResult result = engine.unwrap(tlsEncryptedInput, readBuffer);
          if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
            int newCapacity =
                Math.min(maxTlsReadBufferSize, readBuffer.capacity() + engine.getSession().getApplicationBufferSize());
            if (newCapacity == readBuffer.capacity()) {
              throw new SSLException("TLS handshake data exceeds the frame buffer limit");
            }
            growTlsReadBuffer(newCapacity);
          } else if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
            int bytesRead = readTlsNetwork(channel);
            if (bytesRead == 0) {
              updateTlsInterestOps();
              return false;
            }
            if (bytesRead < 0) {
              throw new IOException("Channel closed during TLS handshake");
            }
          } else {
            ensureTlsResultSucceeded(result, "TLS handshake unwrap");
          }
        }
        case FINISHED, NOT_HANDSHAKING -> {
          updateTlsSessionLimits(engine);
          updateTlsInterestOps();
          return true;
        }
      }
    }
  }

  private void runDelegatedTasks(SSLEngine engine) throws IOException {
    boolean foundTask = false;
    Runnable task;
    while ((task = engine.getDelegatedTask()) != null) {
      foundTask = true;
      task.run();
    }
    if (!foundTask) {
      throw new IOException("TLS engine requested a delegated task but supplied none");
    }
  }

  private static void ensureTlsResultSucceeded(SSLEngineResult result, String operation) throws IOException {
    if (result.getStatus() == SSLEngineResult.Status.CLOSED) {
      throw new IOException(operation + " closed the TLS connection");
    }
    if (result.getStatus() != SSLEngineResult.Status.OK) {
      throw new SSLException(operation + " failed with status " + result.getStatus());
    }
  }

  private boolean flushTlsOutput(SocketChannel channel) throws IOException {
    while (tlsEncryptedOutput.hasRemaining()) {
      if (channel.write(tlsEncryptedOutput) == 0) {
        return false;
      }
    }
    return true;
  }

  private SSLEngineResult wrapTlsIntoOutput(SSLEngine engine, ByteBuffer source, String operation, boolean allowClosed)
      throws IOException {
    int packetBufferSize = engine.getSession().getPacketBufferSize();
    if (tlsEncryptedOutput.capacity() < packetBufferSize) {
      tlsEncryptedOutput = ByteBuffer.allocate(packetBufferSize);
    }
    tlsEncryptedOutput.clear();
    SSLEngineResult result = engine.wrap(source, tlsEncryptedOutput);
    while (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
      tlsEncryptedOutput = ByteBuffer.allocate(Math.max(tlsEncryptedOutput.capacity() * 2, packetBufferSize));
      result = engine.wrap(source, tlsEncryptedOutput);
    }
    if (allowClosed) {
      if (result.getStatus() != SSLEngineResult.Status.CLOSED && result.getStatus() != SSLEngineResult.Status.OK) {
        ensureTlsResultSucceeded(result, operation);
      }
    } else {
      ensureTlsResultSucceeded(result, operation);
    }
    tlsEncryptedOutput.flip();
    return result;
  }

  private int readTlsNetwork(SocketChannel channel) throws IOException {
    tlsEncryptedInput.compact();
    if (!tlsEncryptedInput.hasRemaining()) {
      throw new SSLException("TLS encrypted input exceeds the record buffer limit");
    }
    int bytesRead = channel.read(tlsEncryptedInput);
    tlsEncryptedInput.flip();
    return bytesRead;
  }

  private void flushTlsControlOutput(SocketChannel channel) throws IOException {
    flushTlsOutput(channel);
    updateTlsInterestOps();
  }

  private void writeTlsCloseNotify(SocketChannel channel) throws IOException {
    if (!flushTlsOutput(channel)) {
      updateTlsInterestOps();
      return;
    }
    SSLEngine engine = tlsEngine;
    if (engine == null) {
      finishClose();
      return;
    }
    while (!tlsCloseNotifyGenerated) {
      if (engine.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_TASK) {
        runDelegatedTasks(engine);
      }
      SSLEngineResult result = wrapTlsIntoOutput(engine, EMPTY_BUFFER, "TLS close_notify wrap", true);
      if (result.getStatus() == SSLEngineResult.Status.CLOSED
          || engine.isOutboundDone()
          || result.bytesProduced() == 0) {
        tlsCloseNotifyGenerated = true;
      }
      if (!flushTlsOutput(channel)) {
        updateTlsInterestOps();
        return;
      }
    }
    if (tlsPeerCloseNotifyReceived) {
      finishClose();
    } else {
      updateTlsInterestOps();
    }
  }

  private void handleTlsClose(SocketChannel channel) throws IOException {
    writeTlsCloseNotify(channel);
    if (closed || !tlsCloseNotifyGenerated || tlsEncryptedOutput.hasRemaining()) {
      return;
    }
    if (tlsPeerCloseNotifyReceived) {
      finishClose();
      return;
    }
    readFromChannel(channel);
    if (!closed && tlsPeerCloseNotifyReceived && tlsCloseNotifyGenerated && !tlsEncryptedOutput.hasRemaining()) {
      finishClose();
    }
  }

  private void growTlsReadBuffer(int minCapacity) throws IOException {
    int newCapacity = Math.min(maxTlsReadBufferSize, Math.max(readBuffer.capacity() * 2, minCapacity));
    if (newCapacity == readBuffer.capacity()) {
      throw new SSLException("TLS plaintext exceeds the frame buffer limit");
    }
    ByteBuffer grown = ByteBuffer.allocateDirect(newCapacity);
    readBuffer.flip();
    grown.put(readBuffer);
    readBuffer = grown;
  }

  @Override
  public boolean isConnected() {
    return connectedFlag && !closeRequested.get();
  }

  public @Nullable InetAddress getLocalAddress() {
    return localAddress;
  }

  @Override
  public void send(OUT message) {
    if (closeRequested.get()) {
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
    network.execute(() -> enqueuePayload(payload));
  }

  @Override
  public void send(EncodedMessage<OUT> encoded) {
    if (closeRequested.get()) {
      return;
    }
    byte[] payload = encoded.toByteArray();
    validatePayloadLength(payload.length);
    network.execute(() -> enqueuePayload(payload));
  }

  private static void validatePayloadLength(int length) {
    if (length <= 0 || length > MAX_FRAME_SIZE) {
      throw new IllegalArgumentException("Invalid encoded frame length: " + length);
    }
  }

  private void enqueuePayload(byte[] payload) {
    if (closing || closed) {
      return;
    }
    if (!sendBacklog.isEmpty() || !writeFrame(ByteBuffer.wrap(payload))) {
      sendBacklog.add(payload);
    }
  }

  void sendHeartbeat() {
    if (closeRequested.get() || closing || closed || !connectedFlag) {
      return;
    }
    if (!sendBacklog.isEmpty() || !writeFrame(ByteBuffer.wrap(EMPTY_PAYLOAD))) {
      sendBacklog.addLast(EMPTY_PAYLOAD);
    }
  }

  void timeout() {
    if (closing) {
      finishClose();
    } else {
      notifyError(new IOException("Connection timed out"));
    }
  }

  @Override
  public void connect(SocketAddress socketAddress) {
    network.execute(() -> connectOnSelectorThread(socketAddress));
  }

  private void connectOnSelectorThread(SocketAddress socketAddress) {
    if (closeRequested.get() || closed) {
      return;
    }
    IOException exception = null;
    boolean immediateConnect = false;
    InetAddress localAddress = null;
    SelectionKey newKey = null;
    if (!network.getDeterministic().isPlayback()) {
      Selector selector = network.getSelector();
      try {
        SocketChannel channel = SocketChannel.open();
        try {
          configureChannel(channel);
          boolean success = channel.connect(socketAddress);
          if (success) {
            immediateConnect = true;
            newKey = channel.register(selector, SelectionKey.OP_READ);
            localAddress = channel.socket().getLocalAddress();
          } else {
            newKey = channel.register(selector, SelectionKey.OP_CONNECT);
          }
        } catch (IOException e) {
          channel.close();
          throw e;
        }
      } catch (IOException e) {
        exception = e;
      }
    }
    if (network.getDeterministic().log(exception != null)) {
      notifyError(network.getDeterministic().log(exception));
    } else {
      boolean connected = network.getDeterministic().log(immediateConnect);
      setKey(newKey);
      if (network.getDeterministic().log(localAddress != null)) {
        this.localAddress = network.getDeterministic().log(localAddress);
      }
      if (connected) {
        if (tlsRequired) {
          try {
            startTlsHandshake();
          } catch (IOException e) {
            notifyError(e);
          }
        } else {
          notifyConnected();
        }
      }
    }
  }

  @Override
  public void dnsError(IOException e) {
    network.execute(() -> notifyError(e));
  }

  private void setKey(@Nullable SelectionKey key) {
    this.key = key;
    network.attachToKey(key, this);
  }

  private void doSetWriting() {
    if (!network.getDeterministic().isPlayback() && connectedFlag && key != null && key.isValid()) {
      if (tlsRequired) {
        updateTlsInterestOps();
      } else {
        int newOps = key.interestOps() | SelectionKey.OP_WRITE;
        key.interestOps(newOps);
      }
    }
  }

  private void setWriting() {
    if (closed || writing) {
      return;
    }
    writing = true;
    if (network.getDeterministic().log(key != null)) {
      doSetWriting();
    }
  }

  private void resetWriting() {
    writing = false;
    if (tlsRequired) {
      updateTlsInterestOps();
    } else if (!network.getDeterministic().isPlayback() && key != null && key.isValid()) {
      int newOps = key.interestOps() & ~SelectionKey.OP_WRITE;
      key.interestOps(newOps);
    }
  }

  private void writeBackLog() {
    while (!sendBacklog.isEmpty()) {
      byte[] next = sendBacklog.peekFirst();
      if (writeFrame(ByteBuffer.wrap(next))) {
        sendBacklog.removeFirst();
      } else {
        return;
      }
    }
  }

  private void ensureWriteCapacity(int totalFrameSize) {
    if (totalFrameSize > writeBuffer.capacity() && writeBuffer.position() == 0) {
      int newCapacity = Math.clamp(writeBuffer.capacity() * 2L, totalFrameSize, BUFFER_SIZE);
      writeBuffer = ByteBuffer.allocateDirect(newCapacity);
    }
  }

  private boolean writeFrame(ByteBuffer payload) {
    int length = payload.remaining();
    int totalFrameSize = length + HEADER_SIZE;
    ensureWriteCapacity(totalFrameSize);
    boolean fits = totalFrameSize <= writeBuffer.remaining();
    if (fits) {
      writeBuffer.putInt(length);
      writeBuffer.put(payload);
    }
    int newPosition = network.getDeterministic().log(writeBuffer.position());
    writeBuffer.position(newPosition);
    setWriting();
    return fits;
  }

  private void writeToChannel(@Nullable SocketChannel channel) throws IOException {
    if (tlsRequired) {
      writeTlsToChannel(channel);
      return;
    }
    int bytesWritten;
    do {
      bytesWritten = 0;
      if (writeBuffer.position() > 0) {
        writeBuffer.flip();
        if (!network.getDeterministic().isPlayback() && channel != null) {
          bytesWritten = channel.write(writeBuffer);
        }
        bytesWritten = network.getDeterministic().log(bytesWritten);
        int newPosition = network.getDeterministic().log(writeBuffer.position());
        writeBuffer.position(newPosition);
        writeBuffer.compact();
      }
      writeBackLog();
    } while (bytesWritten > 0);
    if (writeBuffer.position() == 0) {
      resetWriting();
      if (!closed && handler != null) {
        handler.writeBufferDrained(this);
      }
    }
  }

  private void writeTlsToChannel(@Nullable SocketChannel channel) throws IOException {
    int bytesConsumed;
    do {
      bytesConsumed = 0;
      if (writeBuffer.position() > 0) {
        writeBuffer.flip();
        if (!network.getDeterministic().isPlayback() && channel != null) {
          if (flushTlsOutput(channel)) {
            SSLEngine engine = tlsEngine;
            if (engine == null) {
              throw new IOException("TLS engine is not initialized");
            }
            boolean handshakeReady = true;
            if (engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
              handshakeReady = driveTlsHandshake(channel);
            }
            if (handshakeReady && flushTlsOutput(channel)) {
              SSLEngineResult result = wrapTlsIntoOutput(engine, writeBuffer, "TLS application-data wrap", false);
              bytesConsumed = result.bytesConsumed();
              flushTlsOutput(channel);
            }
          }
        }
        bytesConsumed = network.getDeterministic().log(bytesConsumed);
        int newPosition = network.getDeterministic().log(writeBuffer.position());
        writeBuffer.position(newPosition);
        writeBuffer.compact();
      } else if (!network.getDeterministic().isPlayback() && channel != null) {
        flushTlsOutput(channel);
      }
      writeBackLog();
    } while (bytesConsumed > 0);
    updateTlsInterestOps();
    boolean drained = network.getDeterministic().log(writeBuffer.position() == 0 && !tlsEncryptedOutput.hasRemaining());
    if (drained) {
      resetWriting();
      if (!closed && handler != null) {
        handler.writeBufferDrained(this);
      }
    }
  }

  private int readDeterministic(@Nullable SocketChannel channel) throws IOException {
    int oldPosition = readBuffer.position();
    int numBytesRead = -1;
    IOException exception;
    try {
      if (!network.getDeterministic().isPlayback() && channel != null) {
        numBytesRead = tlsRequired ? readTlsPlaintext(channel) : channel.read(readBuffer);
      }
      exception = null;
    } catch (IOException e) {
      exception = e;
    }
    if (network.getDeterministic().log(exception != null)) {
      throw network.getDeterministic().log(exception);
    } else {
      numBytesRead = network.getDeterministic().log(numBytesRead);
    }
    int newPosition = network.getDeterministic().log(readBuffer.position());
    int oldLimit = readBuffer.limit();
    readBuffer.limit(newPosition);
    readBuffer.position(oldPosition);
    network.getDeterministic().log(readBuffer);
    readBuffer.limit(oldLimit);
    return numBytesRead;
  }

  private int readTlsPlaintext(SocketChannel channel) throws IOException {
    SSLEngine engine = tlsEngine;
    if (engine == null) {
      throw new IOException("TLS engine is not initialized");
    }
    int initialPosition = readBuffer.position();
    while (true) {
      if (!closing && engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
        if (!driveTlsHandshake(channel)) {
          return readBuffer.position() - initialPosition;
        }
      }
      if (!tlsEncryptedInput.hasRemaining()) {
        int bytesRead = readTlsNetwork(channel);
        if (bytesRead == 0) {
          return readBuffer.position() - initialPosition;
        }
        if (bytesRead < 0) {
          throw new SSLException("TLS peer closed without close_notify");
        }
      }
      SSLEngineResult result = engine.unwrap(tlsEncryptedInput, readBuffer);
      if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
        int newCapacity =
            Math.min(maxTlsReadBufferSize, readBuffer.capacity() + engine.getSession().getApplicationBufferSize());
        if (newCapacity == readBuffer.capacity()) {
          throw new SSLException("TLS application data exceeds the frame buffer limit");
        }
        growTlsReadBuffer(newCapacity);
      } else if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
        int bytesRead = readTlsNetwork(channel);
        if (bytesRead == 0) {
          return readBuffer.position() - initialPosition;
        }
        if (bytesRead < 0) {
          throw new SSLException("TLS peer closed without close_notify");
        }
      } else if (result.getStatus() == SSLEngineResult.Status.CLOSED) {
        tlsPeerCloseNotifyReceived = true;
        return -1;
      } else {
        if (result.bytesProduced() > 0) {
          return readBuffer.position() - initialPosition;
        }
        if (!closing && engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
          continue;
        }
        if (result.bytesConsumed() == 0) {
          return readBuffer.position() - initialPosition;
        }
      }
    }
  }

  private void growReadBuffer(int minCapacity) {
    int newCapacity = Math.clamp(readBuffer.capacity() * 2L, minCapacity, BUFFER_SIZE);
    ByteBuffer grown = ByteBuffer.allocateDirect(newCapacity);
    grown.put(readBuffer);
    grown.flip();
    readBuffer = grown;
  }

  private void readFromChannel(@Nullable SocketChannel channel) throws IOException {
    boolean bytesRead;
    do {
      int numBytesRead = readDeterministic(channel);
      if (numBytesRead == -1) {
        if (tlsRequired) {
          boolean cleanClose =
              network.getDeterministic().log(!network.getDeterministic().isPlayback() && tlsPeerCloseNotifyReceived);
          if (!cleanClose) {
            throw new SSLException("TLS peer closed without close_notify");
          }
          boolean notifyHandler = !closing && !closeRequested.get();
          close();
          if (notifyHandler && handler != null) {
            handler.closed(this);
          }
          return;
        }
        throw new IOException("Channel closed");
      }
      bytesRead = numBytesRead > 0;
      if (bytesRead) {
        if (closing) {
          readBuffer.clear();
          continue;
        }
        network.resetHeartbeatTimeout(this);
        readBuffer.flip();
        if (!preambleReceived) {
          if (readBuffer.remaining() < PREAMBLE_SIZE) {
            readBuffer.compact();
            continue;
          }
          validateInboundPreamble();
          preambleReceived = true;
        }
        while (!closing && !closed && readBuffer.remaining() >= HEADER_SIZE) {
          int frameLength = readBuffer.getInt(readBuffer.position());
          if (frameLength < 0 || frameLength > MAX_FRAME_SIZE) {
            throw new IOException("Invalid frame length: " + frameLength);
          }
          if (frameLength == 0) {
            readBuffer.position(readBuffer.position() + HEADER_SIZE);
            continue;
          }
          int totalLength = frameLength + HEADER_SIZE;
          if (totalLength > readBuffer.capacity()) {
            growReadBuffer(totalLength);
            break;
          }
          if (readBuffer.remaining() >= totalLength) {
            readBuffer.position(readBuffer.position() + HEADER_SIZE);
            ByteBuffer slice = readBuffer.slice(readBuffer.position(), frameLength);
            readBuffer.position(readBuffer.position() + frameLength);
            IN message = inCodec.decode(slice);
            network.getDeterministic().checkpoint();
            if (handler != null) {
              handler.handle(this, message);
            }
            if (closing || closed) {
              return;
            }
          } else {
            break;
          }
        }
        readBuffer.compact();
      }
    } while (!closed
        && bytesRead
        && network
            .getDeterministic()
            .log(network.getDeterministic().isPlayback() || (channel != null && channel.isOpen())));
  }

  private void validateInboundPreamble() throws IOException {
    int magic = readBuffer.getInt();
    if (magic != PROTOCOL_MAGIC) {
      throw new IOException("Invalid transport magic: 0x" + Integer.toHexString(magic));
    }
    int framingVersion = Byte.toUnsignedInt(readBuffer.get());
    if (framingVersion != FRAMING_VERSION) {
      throw new IOException("Unsupported framing version: " + framingVersion + " (expected " + FRAMING_VERSION + ")");
    }
    int codecId = Byte.toUnsignedInt(readBuffer.get());
    int codecVersion = Short.toUnsignedInt(readBuffer.getShort());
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

  @Override
  public void handle() throws IOException {
    SocketChannel channel =
        !network.getDeterministic().isPlayback() && key != null ? (SocketChannel) key.channel() : null;
    network.getDeterministic().checkpoint();
    InetAddress localAddress = null;
    if (network
        .getDeterministic()
        .log(network.getDeterministic().isPlayback() || (channel != null && !channel.isConnected()))) {
      boolean success = false;
      IOException exception;
      try {
        if (!network.getDeterministic().isPlayback() && channel != null) {
          success = channel.finishConnect();
          if (success) {
            localAddress = channel.socket().getLocalAddress();
          }
        }
        exception = null;
      } catch (IOException e) {
        exception = e;
      }
      if (network.getDeterministic().log(exception != null)) {
        throw network.getDeterministic().log(exception);
      } else {
        success = network.getDeterministic().log(success);
      }
      assert success;
      int interestOps =
          network.getDeterministic().isPlayback()
              ? network.getDeterministic().log(-1)
              : network.getDeterministic().log(key != null ? key.interestOps() : 0);
      int newOps = (interestOps | SelectionKey.OP_READ) & ~SelectionKey.OP_CONNECT;
      if (!network.getDeterministic().isPlayback() && key != null && key.isValid()) {
        key.interestOps(newOps);
      }
      this.localAddress = network.getDeterministic().log(network.getDeterministic().isPlayback() ? null : localAddress);
      if (tlsRequired) {
        startTlsHandshake();
      } else {
        notifyConnected();
      }
    } else {
      network.getDeterministic().checkpoint();
      if (tlsRequired && !tlsHandshakeComplete) {
        boolean handshakeComplete;
        if (network.getDeterministic().isPlayback()) {
          handshakeComplete = network.getDeterministic().log(false);
        } else {
          if (channel == null || !tlsHandshakeStarted) {
            throw new IOException("TLS connection is not ready to complete its handshake");
          }
          handshakeComplete = network.getDeterministic().log(driveTlsHandshake(channel));
        }
        if (handshakeComplete) {
          tlsHandshakeComplete = true;
          notifyConnected();
        }
        if (!tlsHandshakeComplete) {
          return;
        }
      }
      if (tlsRequired
          && !network.getDeterministic().isPlayback()
          && !writing
          && tlsEncryptedOutput.hasRemaining()
          && channel != null) {
        flushTlsControlOutput(channel);
      }
      if (closing) {
        if (channel != null) {
          handleTlsClose(channel);
        } else {
          finishClose();
        }
        return;
      }
      if (!closed && writing) {
        writeToChannel(channel);
      }
      if (!closed && !closing) {
        readFromChannel(channel);
      }
      if (!closed && closing && channel != null) {
        handleTlsClose(channel);
      }
    }
  }

  @Override
  public void handleError(IOException e) {
    notifyError(e);
  }

  private boolean isKeyValid() {
    // double negation because we want the common result to be false, the default logger value
    return !network.getDeterministic().log(network.getDeterministic().isPlayback() || !(key != null && key.isValid()));
  }

  @Override
  public void close() {
    if (!closeRequested.compareAndSet(false, true)) {
      return;
    }
    network.execute(this::closeOnSelectorThread);
  }

  private void closeOnSelectorThread() {
    if (closed || closing) {
      return;
    }
    SSLEngine engine = tlsEngine;
    if (tlsHandshakeComplete
        && engine != null
        && !network.getDeterministic().isPlayback()
        && !network.getDeterministic().isRecording()
        && key != null
        && key.isValid()) {
      closing = true;
      connectedFlag = false;
      network.unregisterForHeartbeat(this);
      network.registerForTlsShutdown(this);
      sendBacklog.clear();
      readBuffer.clear();
      writeBuffer.clear();
      writing = false;
      engine.closeOutbound();
      updateTlsInterestOps();
      return;
    }
    finishClose();
  }

  private void finishClose() {
    if (closed) {
      return;
    }
    closeRequested.set(true);
    closed = true;
    closing = false;
    connectedFlag = false;
    writing = false;
    network.unregisterForHeartbeat(this);
    if (isKeyValid()) {
      SelectionKey activeKey = key;
      network.cancelKey(activeKey);
      if (!network.getDeterministic().isPlayback() && activeKey != null) {
        try {
          activeKey.channel().close();
        } catch (IOException _) {
          // Ignore close errors
        }
      }
    }
    key = null;
    sendBacklog.clear();
    readBuffer.clear();
    writeBuffer.clear();
    if (tlsRequired) {
      tlsEncryptedInput.limit(0);
      tlsEncryptedOutput.limit(0);
    }
  }

  private void notifyConnected() {
    if (!closeRequested.get() && !closing && !closed && !connectedFlag) {
      connectedFlag = true;
      network.registerForHeartbeat(this);
      if (writing) {
        doSetWriting();
      }
      if (handler != null) {
        handler.connected(this);
      }
    }
  }

  private void notifyError(IOException e) {
    if (closed) {
      return;
    }
    boolean notifyHandler = !closing && !closeRequested.get();
    finishClose();
    if (notifyHandler && handler != null) {
      handler.error(this, e);
    }
  }
}
