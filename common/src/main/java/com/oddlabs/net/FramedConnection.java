package com.oddlabs.net;

import com.oddlabs.util.ByteBufferOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Non-blocking TCP [MessageChannel] framing typed messages as `[uint32_be length][payload]` after an 8-byte transport
/// and codec preamble. A zero-length frame (`length == 0`) serves as a transport-level heartbeat.
public final class FramedConnection<OUT, IN> implements MessageChannel<OUT, IN>, Handler, Connectable {
  static final int PROTOCOL_MAGIC = 0x54546D66; // "TTmf"
  static final int FRAMING_VERSION = 1;
  static final int PREAMBLE_SIZE = Integer.BYTES + Byte.BYTES + Byte.BYTES + Short.BYTES;
  static final int MAX_FRAME_SIZE = 65_536;
  private static final int INITIAL_BUFFER_SIZE = 4_096;
  private static final int HEADER_SIZE = Integer.BYTES;
  private static final int BUFFER_SIZE = MAX_FRAME_SIZE + HEADER_SIZE;
  private static final byte[] EMPTY_PAYLOAD = new byte[0];

  private final NetworkSelector network;
  private final MessageCodec<OUT> outCodec;
  private final MessageCodec<IN> inCodec;
  private final @Nullable MessageChannelHandler<OUT, IN> handler;
  private final ByteBufferOutputStream encodeStream = new ByteBufferOutputStream(INITIAL_BUFFER_SIZE, false);
  private final Deque<byte[]> sendBacklog = new ArrayDeque<>();

  private ByteBuffer readBuffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_SIZE);
  private ByteBuffer writeBuffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_SIZE);
  private @Nullable SelectionKey key;
  private @Nullable InetAddress localAddress;
  private boolean connectedFlag;
  private boolean preambleReceived;
  private boolean writing;
  private boolean closed;

  private FramedConnection(
      NetworkSelector network,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    this.network = network;
    this.outCodec = outCodec;
    this.inCodec = inCodec;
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
    this(network, outCodec, inCodec, _ -> handler);
    network.asyncConnect(dnsName, port, this);
  }

  public FramedConnection(
      NetworkSelector network,
      SocketAddress address,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this(network, outCodec, inCodec, _ -> handler);
    connect(address);
  }

  FramedConnection(
      NetworkSelector network,
      @Nullable SelectionKey key,
      MessageCodec<OUT> outCodec,
      MessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    this(network, outCodec, inCodec, handlerFactory);
    setKey(key);
    notifyConnected();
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
    FramedConnection<OUT, IN> connection = new FramedConnection<>(network, outCodec, inCodec, handlerFactory);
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

  @Override
  public boolean isConnected() {
    return connectedFlag;
  }

  public @Nullable InetAddress getLocalAddress() {
    return localAddress;
  }

  @Override
  public void send(OUT message) {
    if (closed) {
      return;
    }
    encodeStream.reset();
    ByteBuffer encoded;
    int length;
    try {
      outCodec.encode(message, encodeStream);
      encoded = encodeStream.buffer();
      length = encoded.position();
    } catch (IOException e) {
      notifyError(e);
      return;
    }
    if (length <= 0 || length > MAX_FRAME_SIZE) {
      throw new IllegalArgumentException("Invalid encoded frame length: " + length);
    }
    encoded.flip();
    if (sendBacklog.isEmpty() && writeFrame(encoded)) {
      return;
    }
    byte[] copy = new byte[encoded.remaining()];
    encoded.get(copy);
    sendBacklog.add(copy);
  }

  @Override
  public void send(EncodedMessage<OUT> encoded) {
    if (closed) {
      return;
    }
    byte[] payload = encoded.bytes();
    if (payload.length == 0 || payload.length > MAX_FRAME_SIZE) {
      throw new IllegalArgumentException("Invalid encoded frame length: " + payload.length);
    }
    if (!sendBacklog.isEmpty() || !writeFrame(ByteBuffer.wrap(payload))) {
      sendBacklog.add(payload);
    }
  }

  void sendHeartbeat() {
    if (closed || !connectedFlag) {
      return;
    }
    if (!sendBacklog.isEmpty() || !writeFrame(ByteBuffer.wrap(EMPTY_PAYLOAD))) {
      sendBacklog.addLast(EMPTY_PAYLOAD);
    }
  }

  void timeout() {
    notifyError(new IOException("Connection timed out"));
  }

  @Override
  public void connect(SocketAddress socketAddress) {
    if (closed) {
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
        notifyConnected();
      }
    }
  }

  @Override
  public void dnsError(IOException e) {
    notifyError(e);
  }

  private void setKey(@Nullable SelectionKey key) {
    this.key = key;
    network.attachToKey(key, this);
  }

  private void doSetWriting() {
    if (!network.getDeterministic().isPlayback() && connectedFlag && key != null && key.isValid()) {
      int newOps = key.interestOps() | SelectionKey.OP_WRITE;
      key.interestOps(newOps);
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
    if (!network.getDeterministic().isPlayback() && key != null && key.isValid()) {
      int newOps = key.interestOps() & ~SelectionKey.OP_WRITE;
      key.interestOps(newOps);
    }
    writing = false;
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

  private int readDeterministic(@Nullable SocketChannel channel) throws IOException {
    int oldPosition = readBuffer.position();
    int numBytesRead = -1;
    IOException exception;
    try {
      if (!network.getDeterministic().isPlayback() && channel != null) {
        numBytesRead = channel.read(readBuffer);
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
        throw new IOException("Channel closed");
      }
      bytesRead = numBytesRead > 0;
      if (bytesRead) {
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
        while (!closed && readBuffer.remaining() >= HEADER_SIZE) {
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
            if (closed) {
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
      notifyConnected();
    } else {
      network.getDeterministic().checkpoint();
      if (writing) {
        writeToChannel(channel);
      }
      if (!closed) {
        readFromChannel(channel);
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
    if (closed) {
      return;
    }
    closed = true;
    connectedFlag = false;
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
  }

  private void notifyConnected() {
    if (!closed && !connectedFlag) {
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
    close();
    if (handler != null) {
      handler.error(this, e);
    }
  }
}
