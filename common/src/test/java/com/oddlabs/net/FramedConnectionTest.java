package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Unit tests for [FramedConnection] framing, buffering, and lifecycle handling.
@Timeout(15)
final class FramedConnectionTest {

  private static final MessageCodec<byte[]> RAW_CODEC =
      new MessageCodec<>() {
        @Override
        public WireFormat format() {
          return WireFormat.RAW_V1;
        }

        @Override
        public void encode(byte[] message, OutputStream out) throws IOException {
          out.write(message, 0, message.length);
        }

        @Override
        public byte[] decode(ByteBuffer in) {
          byte[] bytes = new byte[in.remaining()];
          in.get(bytes);
          return bytes;
        }
      };

  private static void tickUntil(NetworkSelector network, java.util.function.BooleanSupplier condition)
      throws InterruptedException {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for network condition");
  }

  private static void writeFully(SocketChannel channel, ByteBuffer buf) throws IOException, InterruptedException {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (buf.hasRemaining() && System.nanoTime() < deadline) {
      channel.write(buf);
      if (buf.hasRemaining()) {
        Thread.sleep(1);
      }
    }
    assertEquals(0, buf.remaining(), "Timed out writing frame bytes");
  }

  private static SocketConnectionListener acceptSingle(
      NetworkSelector network,
      AtomicReference<MessageChannel<byte[], byte[]>> acceptedRef,
      MessageChannelHandler<byte[], byte[]> serverHandler) {
    return new SocketConnectionListener(
        network,
        InetAddress.getLoopbackAddress(),
        0,
        new ConnectionListenerInterface<>() {
          @Override
          public void error(ConnectionListener listener, IOException e) {}

          @Override
          public void incomingConnection(ConnectionListener listener, InetAddress address) {
            acceptedRef.set(
                ((SocketConnectionListener) listener).acceptFramedConnection(RAW_CODEC, RAW_CODEC, serverHandler));
          }
        });
  }

  @Test
  void largeFrameAndBacklogRoundTripSuccessfully() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                  received.add(message);
                }

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
              })) {
        AtomicBoolean drained = new AtomicBoolean();
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                  @Override
                  public void writeBufferDrained(MessageChannel<byte[], byte[]> conn) {
                    drained.set(true);
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
                });

        // Large payload (> initial 4 KB buffer) followed by backlog of 20 frames (80 KB total)
        byte[] large = new byte[16_384];
        Arrays.fill(large, (byte) 0x5A);
        client.send(large);
        for (int i = 0; i < 20; i++) {
          byte[] chunk = new byte[4_000];
          Arrays.fill(chunk, (byte) i);
          client.send(chunk);
        }

        tickUntil(network, () -> received.size() == 21 && drained.get());
        assertArrayEquals(large, received.getFirst());
        for (int i = 0; i < 20; i++) {
          assertEquals(4_000, received.get(i + 1).length);
          assertEquals((byte) i, received.get(i + 1)[0]);
        }

        client.close();
        if (serverConn.get() != null) {
          serverConn.get().close();
        }
      }
    }
  }

  @Test
  void fragmentedHeaderAndPayloadAreReassembled() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
              acceptSingle(
                  network,
                  serverConn,
                  new MessageChannelHandler<>() {
                    @Override
                    public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                      received.add(message);
                    }

                    @Override
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
                  });
          SocketChannel rawClient =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawClient.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        byte[] payload = "fragmented-json-frame".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteBuffer frame = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE + Integer.BYTES + payload.length);
        FramedConnection.writePreamble(frame, RAW_CODEC.format());
        frame.putInt(payload.length);
        frame.put(payload);
        frame.flip();

        while (frame.hasRemaining()) {
          ByteBuffer singleByte = ByteBuffer.wrap(new byte[] {frame.get()});
          writeFully(rawClient, singleByte);
          network.tick();
        }

        tickUntil(network, () -> received.size() == 1);
        assertArrayEquals(payload, received.getFirst());
      }
    }
  }

  @Test
  void invalidFrameLengthsTriggerIOExceptionAndClose() throws Exception {
    int[] invalidLengths = {0, -1, FramedConnection.MAX_FRAME_SIZE + 1};
    for (int badLength : invalidLengths) {
      try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
        AtomicReference<IOException> errorRef = new AtomicReference<>();
        AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
        try (SocketConnectionListener listener =
                acceptSingle(
                    network,
                    serverConn,
                    new MessageChannelHandler<>() {
                      @Override
                      public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                      @Override
                      public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                        errorRef.set(e);
                      }
                    });
            SocketChannel rawClient =
                SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
          rawClient.configureBlocking(false);
          tickUntil(network, () -> serverConn.get() != null);

          ByteBuffer badHeader = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE + Integer.BYTES);
          FramedConnection.writePreamble(badHeader, RAW_CODEC.format());
          badHeader.putInt(badLength);
          badHeader.flip();
          writeFully(rawClient, badHeader);

          tickUntil(network, () -> errorRef.get() != null);
          assertInstanceOf(IOException.class, errorRef.get());
          assertTrue(errorRef.get().getMessage().contains("Invalid frame length"));
        }
      }
    }
  }

  @Test
  void reentrantCloseStopsDecodingRemainingBufferedFramesAndSendAfterCloseIsNoOp() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
              acceptSingle(
                  network,
                  serverConn,
                  new MessageChannelHandler<>() {
                    @Override
                    public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                      received.add(message);
                      conn.close();
                      // Sending after close must be a safe no-op (no CancelledKeyException)
                      conn.send(new byte[] {1, 2, 3});
                    }

                    @Override
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
                  });
          SocketChannel rawClient =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawClient.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        byte[] first = "first".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] second = "second".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteBuffer batch =
            ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE + Integer.BYTES * 2 + first.length + second.length);
        FramedConnection.writePreamble(batch, RAW_CODEC.format());
        batch.putInt(first.length).put(first);
        batch.putInt(second.length).put(second);
        batch.flip();
        writeFully(rawClient, batch);

        tickUntil(network, () -> received.size() == 1);
        for (int i = 0; i < 10; i++) {
          network.tick();
          Thread.sleep(1);
        }
        assertEquals(1, received.size(), "Close during handle must stop decoding buffered frames");
        assertArrayEquals(first, received.getFirst());
        assertNotNull(serverConn.get());
        serverConn.get().send(new byte[] {4, 5, 6});
      }
    }
  }

  @Test
  void dnsErrorDeliversIOExceptionOnceToHandlerAndCloses() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      List<IOException> delivered = new ArrayList<>();
      FramedConnection<byte[], byte[]> conn =
          new FramedConnection<>(
              network,
              "127.0.0.1",
              1,
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> c, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> c, IOException e) {
                  delivered.add(e);
                }
              });
      IOException failure = new IOException("simulated failure");
      conn.dnsError(failure);
      conn.dnsError(new IOException("duplicate failure"));

      assertEquals(List.of(failure), delivered);
      assertFalse(conn.isConnected());
      conn.close();
    }
  }

  @Test
  void serdeCodecAndEncodedMessageBroadcastRoundTrip() throws Exception {
    SerdeMessageCodec<SerdeMessageCodecTest.TestEnvelope> codec =
        new SerdeMessageCodec<>(SerdeMessageCodecTest.TestEnvelope.class);
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      List<SerdeMessageCodecTest.TestEnvelope> received = new ArrayList<>();
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicReference<MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>>
          serverConn = new AtomicReference<>();

      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              network,
              InetAddress.getLoopbackAddress(),
              0,
              new ConnectionListenerInterface<>() {
                @Override
                public void error(ConnectionListener connListener, IOException e) {}

                @Override
                public void incomingConnection(ConnectionListener connListener, InetAddress address) {
                  serverConn.set(
                      ((SocketConnectionListener) connListener)
                          .acceptFramedConnection(
                              codec,
                              codec,
                              new MessageChannelHandler<>() {
                                @Override
                                public void connected(
                                    MessageChannel<
                                            SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                        conn) {
                                  serverConnected.incrementAndGet();
                                }

                                @Override
                                public void handle(
                                    MessageChannel<
                                            SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                        conn,
                                    SerdeMessageCodecTest.TestEnvelope message) {
                                  received.add(message);
                                }

                                @Override
                                public void error(
                                    MessageChannel<
                                            SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                        conn,
                                    IOException e) {}
                              }));
                }
              })) {
        FramedConnection<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                codec,
                codec,
                new MessageChannelHandler<>() {
                  @Override
                  public void connected(
                      MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> conn) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void handle(
                      MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> conn,
                      SerdeMessageCodecTest.TestEnvelope message) {}

                  @Override
                  public void error(
                      MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> conn,
                      IOException e) {}
                });

        var inner = new SerdeMessageCodecTest.TestEnvelope.Inner("payload", 12);
        var nested = new SerdeMessageCodecTest.TestEnvelope.Nested("outer", codec.encodePayload(inner));
        var ping = new SerdeMessageCodecTest.TestEnvelope.Ping(42);
        client.send(nested);
        client.send(codec.encodeMessage(ping));

        tickUntil(network, () -> received.size() == 2 && clientConnected.get() == 1 && serverConnected.get() == 1);
        assertEquals(List.of(nested, ping), received);
        assertEquals(
            inner, codec.decodePayload(((SerdeMessageCodecTest.TestEnvelope.Nested) received.get(0)).payload()));

        client.close();
        if (serverConn.get() != null) {
          serverConn.get().close();
        }
      }
    }
  }

  @Test
  void closeDuringConnectedCallbackCancelsChannelCleanly() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      AtomicInteger serverConnected = new AtomicInteger();
      List<byte[]> serverReceived = new ArrayList<>();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void connected(MessageChannel<byte[], byte[]> conn) {
                  serverConnected.incrementAndGet();
                  conn.close();
                }

                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                  serverReceived.add(message);
                }

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                    clientError.set(e);
                  }
                });

        client.send("ignored".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        tickUntil(network, () -> serverConnected.get() == 1 && clientError.get() != null);
        MessageChannel<byte[], byte[]> accepted = serverConn.get();
        assertNotNull(accepted);
        assertFalse(accepted.isConnected());
        assertEquals(0, serverReceived.size());
        client.close();
      }
    }
  }

  @Test
  void outboundEmptyAndOversizedFramesThrowIllegalArgumentException() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      FramedConnection<byte[], byte[]> conn =
          new FramedConnection<>(network, "127.0.0.1", 1, RAW_CODEC, RAW_CODEC, null);
      assertThrows(IllegalArgumentException.class, () -> conn.send(new byte[0]));
      assertThrows(IllegalArgumentException.class, () -> conn.send(new byte[FramedConnection.MAX_FRAME_SIZE + 1]));
      assertThrows(IllegalArgumentException.class, () -> conn.send(new EncodedMessage<>(new byte[0])));
      assertThrows(
          IllegalArgumentException.class,
          () -> conn.send(new EncodedMessage<>(new byte[FramedConnection.MAX_FRAME_SIZE + 1])));
      conn.close();
    }
  }

  @Test
  void remotePeerCloseDeliversIOExceptionToHandler() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                  errorRef.set(e);
                }
              })) {
        try (SocketChannel rawClient =
            SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
          rawClient.configureBlocking(false);
          tickUntil(network, () -> serverConn.get() != null);
          rawClient.shutdownOutput();
          tickUntil(network, () -> errorRef.get() != null);
        }
        assertInstanceOf(IOException.class, errorRef.get());
        assertEquals("Channel closed", errorRef.get().getMessage());
      }
    }
  }

  @Test
  void invalidPreambleMagicTriggersIOExceptionAndClose() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
              acceptSingle(
                  network,
                  serverConn,
                  new MessageChannelHandler<>() {
                    @Override
                    public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                    @Override
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                      errorRef.set(e);
                    }
                  });
          SocketChannel rawClient =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawClient.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        ByteBuffer badMagic = ByteBuffer.wrap("GET / HT".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        writeFully(rawClient, badMagic);

        tickUntil(network, () -> errorRef.get() != null);
        assertInstanceOf(IOException.class, errorRef.get());
        assertTrue(errorRef.get().getMessage().contains("Invalid transport magic"));
      }
    }
  }

  @Test
  void unsupportedFramingVersionTriggersIOExceptionAndClose() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
              acceptSingle(
                  network,
                  serverConn,
                  new MessageChannelHandler<>() {
                    @Override
                    public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                    @Override
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                      errorRef.set(e);
                    }
                  });
          SocketChannel rawClient =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawClient.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        ByteBuffer badVersion = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE);
        badVersion.putInt(FramedConnection.PROTOCOL_MAGIC);
        badVersion.put((byte) 99);
        badVersion.put((byte) WireFormat.CODEC_RAW);
        badVersion.putShort((short) 1);
        badVersion.flip();
        writeFully(rawClient, badVersion);

        tickUntil(network, () -> errorRef.get() != null);
        assertInstanceOf(IOException.class, errorRef.get());
        assertTrue(errorRef.get().getMessage().contains("Unsupported framing version"));
      }
    }
  }

  @Test
  void mismatchedCodecFormatTriggersIOExceptionAndClose() throws Exception {
    WireFormat[] mismatchedFormats = {
      new WireFormat(WireFormat.CODEC_CBOR, 1), new WireFormat(WireFormat.CODEC_JSON, 2)
    };
    SerdeMessageCodec<SerdeMessageCodecTest.TestEnvelope> serverCodec =
        new SerdeMessageCodec<>(SerdeMessageCodecTest.TestEnvelope.class);

    for (WireFormat clientFormat : mismatchedFormats) {
      SerdeMessageCodec<SerdeMessageCodecTest.TestEnvelope> clientCodec =
          new SerdeMessageCodec<>(SerdeMessageCodecTest.TestEnvelope.class, clientFormat);
      try (NetworkSelector network = new NetworkSelector(new NotDeterministic())) {
        AtomicReference<IOException> serverError = new AtomicReference<>();
        AtomicReference<IOException> clientError = new AtomicReference<>();
        AtomicReference<MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>>
            serverConn = new AtomicReference<>();

        try (SocketConnectionListener listener =
            new SocketConnectionListener(
                network,
                InetAddress.getLoopbackAddress(),
                0,
                new ConnectionListenerInterface<>() {
                  @Override
                  public void error(ConnectionListener connListener, IOException e) {}

                  @Override
                  public void incomingConnection(ConnectionListener connListener, InetAddress address) {
                    serverConn.set(
                        ((SocketConnectionListener) connListener)
                            .acceptFramedConnection(
                                serverCodec,
                                serverCodec,
                                new MessageChannelHandler<>() {
                                  @Override
                                  public void handle(
                                      MessageChannel<
                                              SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                          conn,
                                      SerdeMessageCodecTest.TestEnvelope message) {}

                                  @Override
                                  public void error(
                                      MessageChannel<
                                              SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                          conn,
                                      IOException e) {
                                    serverError.set(e);
                                  }
                                }));
                  }
                })) {
          FramedConnection<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> client =
              new FramedConnection<>(
                  network,
                  new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                  clientCodec,
                  clientCodec,
                  new MessageChannelHandler<>() {
                    @Override
                    public void handle(
                        MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> conn,
                        SerdeMessageCodecTest.TestEnvelope message) {}

                    @Override
                    public void error(
                        MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope> conn,
                        IOException e) {
                      clientError.set(e);
                    }
                  });

          tickUntil(network, () -> serverError.get() != null && clientError.get() != null);
          assertTrue(serverError.get().getMessage().contains("Incompatible wire format"));
          assertTrue(clientError.get().getMessage().contains("Incompatible wire format"));
          client.close();
          if (serverConn.get() != null) {
            serverConn.get().close();
          }
        }
      }
    }
  }
}
