package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
      throws IOException, InterruptedException {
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

  @Test
  void earlierHeartbeatDeadlineDoesNotDelayTlsHandshakeTimeout() throws Exception {
    AtomicLong now = new AtomicLong();
    try (NetworkSelector network = new NetworkSelector(now::get)) {
      MessageChannelHandler<byte[], byte[]> noOpHandler =
          new MessageChannelHandler<>() {
            @Override
            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

            @Override
            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
          };
      FramedConnection<byte[], byte[]> heartbeatConnection =
          FramedConnection.unconnectedForTest(network, RAW_CODEC, RAW_CODEC, noOpHandler);
      network.registerForHeartbeat(heartbeatConnection);
      AtomicReference<IOException> timeout = new AtomicReference<>();
      FramedConnection<byte[], byte[]> handshakingConnection =
          FramedConnection.unconnectedForTest(
              network,
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                  timeout.set(e);
                }
              });
      network.registerForHeartbeat(handshakingConnection);
      now.set(100L);
      network.registerForTlsHandshake(handshakingConnection);
      now.set(100L + NetworkSelector.TLS_HANDSHAKE_TIMEOUT_MILLIS);

      network.tick();

      assertNotNull(timeout.get());
      assertEquals("Connection timed out", timeout.get().getMessage());
    }
  }

  @Test
  void selectorCloseWaitsForActiveCallback() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
      AtomicReference<MessageChannel<byte[], byte[]>> serverConnection = new AtomicReference<>();
      CountDownLatch callbackEntered = new CountDownLatch(1);
      CountDownLatch releaseCallback = new CountDownLatch(1);
      CountDownLatch closeCompleted = new CountDownLatch(1);
      AtomicReference<Throwable> failure = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConnection,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                  callbackEntered.countDown();
                  try {
                    if (!releaseCallback.await(5, TimeUnit.SECONDS)) {
                      throw new AssertionError("Timed out waiting to release message callback");
                    }
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                  }
                }

                @Override
                public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
              })) {
        AtomicInteger connected = new AtomicInteger();
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    connected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
                });
        tickUntil(network, () -> connected.get() == 1 && serverConnection.get() != null);
        client.send(new byte[] {1});

        Thread ticker =
            new Thread(() -> {
              try {
                while (callbackEntered.getCount() > 0) {
                  network.tick();
                }
              } catch (Throwable e) {
                failure.compareAndSet(null, e);
              }
            });
        Thread closer =
            new Thread(() -> {
              try {
                network.close();
              } catch (Throwable e) {
                failure.compareAndSet(null, e);
              } finally {
                closeCompleted.countDown();
              }
            });
        ticker.start();
        assertTrue(callbackEntered.await(5, TimeUnit.SECONDS), "Message callback was not entered");
        closer.start();

        boolean closedDuringCallback = closeCompleted.await(100, TimeUnit.MILLISECONDS);
        releaseCallback.countDown();
        ticker.join(TimeUnit.SECONDS.toMillis(5));
        closer.join(TimeUnit.SECONDS.toMillis(5));

        assertFalse(closedDuringCallback, "Selector closed during its callback");

        assertFalse(ticker.isAlive(), "Selector tick did not finish");
        assertFalse(closer.isAlive(), "Selector close did not finish");
        assertNull(failure.get());
      }
    }
  }

  private static SocketConnectionListener acceptSingle(
      NetworkSelector network,
      AtomicReference<MessageChannel<byte[], byte[]>> acceptedRef,
      MessageChannelHandler<byte[], byte[]> serverHandler) {
    return new SocketConnectionListener(
        network,
        InetAddress.getLoopbackAddress(),
        0,
        new ConnectionListenerInterface() {
          @Override
          public void error(SocketConnectionListener listener, IOException e) {}

          @Override
          public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
            acceptedRef.set(listener.acceptFramedConnection(RAW_CODEC, RAW_CODEC, serverHandler));
          }
        });
  }

  @Test
  void largeFrameAndBacklogRoundTripSuccessfully() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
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
        assertNotNull(client.getLocalAddress());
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
  void concurrentSendsAndClosesAreSerializedOnSelectorThread() throws Exception {
    int workerCount = 4;
    int messagesPerWorker = 128;
    int messageCount = workerCount * messagesPerWorker;
    try (NetworkSelector network = new NetworkSelector()) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      AtomicBoolean serverDisconnected = new AtomicBoolean();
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
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                  serverDisconnected.set(true);
                }
              })) {
        AtomicInteger connected = new AtomicInteger();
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
                  public void connected(MessageChannel<byte[], byte[]> conn) {
                    connected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
                });
        tickUntil(network, () -> connected.get() == 1 && serverConn.get() != null);

        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> senderFailure = new AtomicReference<>();
        List<Thread> senders = new ArrayList<>();
        for (int worker = 0; worker < workerCount; worker++) {
          int workerId = worker;
          Thread sender =
              new Thread(() -> {
                try {
                  start.await();
                  for (int message = 0; message < messagesPerWorker; message++) {
                    byte[] payload = ByteBuffer.allocate(Long.BYTES).putInt(workerId).putInt(message).array();
                    client.send(payload);
                  }
                } catch (Throwable e) {
                  senderFailure.compareAndSet(null, e);
                }
              });
          senders.add(sender);
          sender.start();
        }
        start.countDown();
        for (Thread sender : senders) {
          sender.join(TimeUnit.SECONDS.toMillis(5));
          assertFalse(sender.isAlive(), "Sender thread did not finish");
        }
        assertNull(senderFailure.get());

        tickUntil(network, () -> received.size() == messageCount);
        Set<Long> expected = new HashSet<>();
        Set<Long> actual = new HashSet<>();
        for (int worker = 0; worker < workerCount; worker++) {
          for (int message = 0; message < messagesPerWorker; message++) {
            expected.add(((long) worker << Integer.SIZE) | message);
          }
        }
        for (byte[] payload : received) {
          assertEquals(Long.BYTES, payload.length);
          assertTrue(actual.add(ByteBuffer.wrap(payload).getLong()), "Duplicate frame received");
        }
        assertEquals(expected, actual);

        CountDownLatch closeStart = new CountDownLatch(1);
        List<Thread> closers = new ArrayList<>();
        for (int i = 0; i < workerCount; i++) {
          Thread closer =
              new Thread(() -> {
                try {
                  closeStart.await();
                  client.close();
                } catch (Throwable e) {
                  senderFailure.compareAndSet(null, e);
                }
              });
          closers.add(closer);
          closer.start();
        }
        closeStart.countDown();
        for (Thread closer : closers) {
          closer.join(TimeUnit.SECONDS.toMillis(5));
          assertFalse(closer.isAlive(), "Closer thread did not finish");
        }
        assertNull(senderFailure.get());
        assertFalse(client.isConnected());
        client.send(new byte[] {1});
        tickUntil(network, serverDisconnected::get);
      }
    }
  }

  @Test
  void fragmentedHeaderAndPayloadAreReassembled() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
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
    int[] invalidLengths = {-1, FramedConnection.MAX_FRAME_SIZE + 1};
    for (int badLength : invalidLengths) {
      try (NetworkSelector network = new NetworkSelector()) {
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
    try (NetworkSelector network = new NetworkSelector()) {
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
  void serdeCodecAndEncodedMessageBroadcastRoundTrip() throws Exception {
    SerdeMessageCodec<SerdeMessageCodecTest.TestEnvelope> codec =
        new SerdeMessageCodec<>(SerdeMessageCodecTest.TestEnvelope.class);
    try (NetworkSelector network = new NetworkSelector()) {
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
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener connListener, IOException e) {}

                @Override
                public void incomingConnection(SocketConnectionListener connListener, InetAddress address) {
                  serverConn.set(
                      connListener.acceptFramedConnection(
                          codec,
                          codec,
                          new MessageChannelHandler<>() {
                            @Override
                            public void connected(
                                MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                    conn) {
                              serverConnected.incrementAndGet();
                            }

                            @Override
                            public void handle(
                                MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                    conn,
                                SerdeMessageCodecTest.TestEnvelope message) {
                              received.add(message);
                            }

                            @Override
                            public void error(
                                MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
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
    try (NetworkSelector network = new NetworkSelector()) {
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
    try (NetworkSelector network = new NetworkSelector()) {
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
    try (NetworkSelector network = new NetworkSelector()) {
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
    try (NetworkSelector network = new NetworkSelector()) {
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
    try (NetworkSelector network = new NetworkSelector()) {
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
      try (NetworkSelector network = new NetworkSelector()) {
        AtomicReference<IOException> serverError = new AtomicReference<>();
        AtomicReference<IOException> clientError = new AtomicReference<>();
        AtomicReference<MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>>
            serverConn = new AtomicReference<>();

        try (SocketConnectionListener listener =
            new SocketConnectionListener(
                network,
                InetAddress.getLoopbackAddress(),
                0,
                new ConnectionListenerInterface() {
                  @Override
                  public void error(SocketConnectionListener connListener, IOException e) {}

                  @Override
                  public void incomingConnection(SocketConnectionListener connListener, InetAddress address) {
                    serverConn.set(
                        connListener.acceptFramedConnection(
                            serverCodec,
                            serverCodec,
                            new MessageChannelHandler<>() {
                              @Override
                              public void handle(
                                  MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
                                      conn,
                                  SerdeMessageCodecTest.TestEnvelope message) {}

                              @Override
                              public void error(
                                  MessageChannel<SerdeMessageCodecTest.TestEnvelope, SerdeMessageCodecTest.TestEnvelope>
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

  @Test
  void zeroLengthHeartbeatFrameIsIgnoredAndDoesNotInvokeHandler() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<IOException> errorRef = new AtomicReference<>();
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
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                      errorRef.set(e);
                    }
                  });
          SocketChannel rawClient =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawClient.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        byte[] appPayload = {10, 20, 30};
        ByteBuffer out = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE + Integer.BYTES * 2 + appPayload.length);
        FramedConnection.writePreamble(out, RAW_CODEC.format());
        out.putInt(0);
        out.putInt(appPayload.length);
        out.put(appPayload);
        out.flip();
        writeFully(rawClient, out);

        tickUntil(network, () -> !received.isEmpty());
        assertEquals(1, received.size());
        assertArrayEquals(appPayload, received.getFirst());
        assertNull(errorRef.get());
        serverConn.get().close();
      }
    }
  }

  @Test
  void heartbeatsKeepIdleConnectionAlivePastTimeout() throws Exception {
    AtomicLong now = new AtomicLong(1_000L);
    try (NetworkSelector network = new NetworkSelector(now::get)) {
      List<byte[]> serverReceived = new ArrayList<>();
      List<byte[]> clientReceived = new ArrayList<>();
      AtomicReference<IOException> serverError = new AtomicReference<>();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                  serverReceived.add(message);
                }

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                  serverError.set(e);
                }
              })) {
        AtomicBoolean clientConnected = new AtomicBoolean();
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void connected(MessageChannel<byte[], byte[]> conn) {
                    clientConnected.set(true);
                  }

                  @Override
                  public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {
                    clientReceived.add(message);
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                    clientError.set(e);
                  }
                });

        tickUntil(network, () -> clientConnected.get() && serverConn.get() != null);

        for (int step = 0; step < 3; step++) {
          now.addAndGet(NetworkSelector.HEARTBEAT_INTERVAL_MILLIS + 100L);
          for (int i = 0; i < 20; i++) {
            network.tick();
            Thread.sleep(2);
          }
        }

        assertTrue(client.isConnected());
        assertTrue(serverConn.get().isConnected());
        assertNull(clientError.get());
        assertNull(serverError.get());
        assertTrue(clientReceived.isEmpty());
        assertTrue(serverReceived.isEmpty());

        byte[] ping = {1, 2, 3};
        client.send(ping);
        tickUntil(network, () -> serverReceived.size() == 1);
        assertArrayEquals(ping, serverReceived.getFirst());

        client.close();
        serverConn.get().close();
      }
    }
  }

  @Test
  void silentPeerTimesOutAfterHeartbeatTimeout() throws Exception {
    AtomicLong now = new AtomicLong(5_000L);
    try (NetworkSelector network = new NetworkSelector(now::get)) {
      AtomicReference<IOException> serverError = new AtomicReference<>();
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
                      serverError.set(e);
                    }
                  });
          SocketChannel silentPeer =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        silentPeer.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        ByteBuffer preamble = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE);
        FramedConnection.writePreamble(preamble, RAW_CODEC.format());
        preamble.flip();
        writeFully(silentPeer, preamble);

        ByteBuffer sink = ByteBuffer.allocate(64);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (sink.position() < FramedConnection.PREAMBLE_SIZE && System.nanoTime() < deadline) {
          network.tick();
          silentPeer.read(sink);
          Thread.sleep(1);
        }

        now.addAndGet(NetworkSelector.HEARTBEAT_TIMEOUT_MILLIS + 1L);
        network.tick();

        assertNotNull(serverError.get());
        assertTrue(serverError.get().getMessage().contains("timed out"));
        assertFalse(serverConn.get().isConnected());
      }
    }
  }

  @Test
  void inboundDataResetsHeartbeatTimeout() throws Exception {
    AtomicLong now = new AtomicLong(1_000L);
    try (NetworkSelector network = new NetworkSelector(now::get)) {
      List<byte[]> received = new ArrayList<>();
      AtomicReference<IOException> serverError = new AtomicReference<>();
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
                    public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                      serverError.set(e);
                    }
                  });
          SocketChannel rawPeer =
              SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()))) {
        rawPeer.configureBlocking(false);
        tickUntil(network, () -> serverConn.get() != null);

        byte[] payload = {7, 8, 9};
        ByteBuffer preamble = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE);
        FramedConnection.writePreamble(preamble, RAW_CODEC.format());
        preamble.flip();
        writeFully(rawPeer, preamble);
        ByteBuffer sink = ByteBuffer.allocate(64);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (sink.position() < FramedConnection.PREAMBLE_SIZE && System.nanoTime() < deadline) {
          network.tick();
          rawPeer.read(sink);
          Thread.sleep(1);
        }

        // Advance near timeout, then send inbound application frame to reset timeout deadline
        long threeMinutes = TimeUnit.MINUTES.toMillis(3);
        now.addAndGet(threeMinutes);
        ByteBuffer frame = ByteBuffer.allocate(Integer.BYTES + payload.length);
        frame.putInt(payload.length);
        frame.put(payload);
        frame.flip();
        writeFully(rawPeer, frame);
        tickUntil(network, () -> received.size() == 1);

        // Advancing past the original 4-minute deadline should NOT time out because inbound data reset it
        now.addAndGet(TimeUnit.MINUTES.toMillis(2));
        network.tick();
        assertNull(serverError.get());
        assertTrue(serverConn.get().isConnected());

        // Advancing past 4 minutes from the inbound frame DOES time out
        now.addAndGet(TimeUnit.MINUTES.toMillis(2) + 1L);
        network.tick();
        assertNotNull(serverError.get());
        assertTrue(serverError.get().getMessage().contains("timed out"));
        assertFalse(serverConn.get().isConnected());
      }
    }
  }

  @Test
  void tickBlockingWakesOnHeartbeatDeadline() throws Exception {
    AtomicLong now = new AtomicLong(10_000L);
    try (NetworkSelector network = new NetworkSelector(now::get)) {
      AtomicBoolean clientConnected = new AtomicBoolean();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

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
                  public void connected(MessageChannel<byte[], byte[]> conn) {
                    clientConnected.set(true);
                  }

                  @Override
                  public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
                });

        tickUntil(network, () -> clientConnected.get() && serverConn.get() != null);

        now.set(10_000L + NetworkSelector.HEARTBEAT_INTERVAL_MILLIS - 30L);
        long startNanos = System.nanoTime();
        network.tickBlocking();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        assertTrue(
            elapsedMillis < 1_000L, "Expected tickBlocking() to wake on heartbeat deadline, took " + elapsedMillis);

        client.close();
        serverConn.get().close();
      }
    }
  }

  @Test
  void sendRoutesEncodeIOExceptionToErrorHandler() throws Exception {
    MessageCodec<byte[]> failingEncoderCodec =
        new MessageCodec<>() {
          @Override
          public WireFormat format() {
            return WireFormat.RAW_V1;
          }

          @Override
          public void encode(byte[] message, OutputStream out) throws IOException {
            throw new IOException("simulated encode failure");
          }

          @Override
          public byte[] decode(ByteBuffer in) throws IOException {
            return RAW_CODEC.decode(in);
          }
        };

    try (NetworkSelector network = new NetworkSelector()) {
      AtomicBoolean clientConnected = new AtomicBoolean();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      AtomicReference<MessageChannel<byte[], byte[]>> serverConn = new AtomicReference<>();
      try (SocketConnectionListener listener =
          acceptSingle(
              network,
              serverConn,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {}
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                network,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
                failingEncoderCodec,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void connected(MessageChannel<byte[], byte[]> conn) {
                    clientConnected.set(true);
                  }

                  @Override
                  public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                  @Override
                  public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                    clientError.set(e);
                  }
                });

        tickUntil(network, () -> clientConnected.get() && serverConn.get() != null);

        client.send(new byte[] {1, 2, 3});
        network.tick();

        assertNotNull(clientError.get());
        assertEquals("simulated encode failure", clientError.get().getMessage());
        assertFalse(client.isConnected());
        serverConn.get().close();
      }
    }
  }

  @Test
  void outboundQueueOverflowDeliversErrorAndCloses() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      FramedConnection<byte[], byte[]> conn =
          FramedConnection.unconnectedForTest(
              network,
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                  errorRef.set(e);
                }
              });

      byte[] maxFrame = new byte[FramedConnection.MAX_FRAME_SIZE];
      for (int i = 0; i < 64; i++) {
        conn.send(maxFrame);
      }
      network.tick();

      assertNotNull(errorRef.get());
      assertEquals("Outbound send queue overflow", errorRef.get().getMessage());
      assertTrue(conn.isClosed());
    }
  }

  @Test
  void dnsResolutionFailureDeliversErrorAndCloses() throws Exception {
    try (NetworkSelector network = new NetworkSelector()) {
      List<IOException> delivered = new ArrayList<>();
      FramedConnection<byte[], byte[]> conn =
          FramedConnection.withResolverForTest(
              network,
              () -> {
                throw new UnknownHostException("nonexistent.invalid");
              },
              12_345,
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                  delivered.add(e);
                }
              });

      tickUntil(network, () -> !delivered.isEmpty());
      assertEquals(1, delivered.size());
      assertInstanceOf(UnknownHostException.class, delivered.getFirst());
      assertTrue(conn.isClosed());
    }
  }

  @Test
  void connectFailureDeliversErrorAndCloses() throws Exception {
    int unusedPort;
    try (ServerSocket ephemeral = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      unusedPort = ephemeral.getLocalPort();
    }

    try (NetworkSelector network = new NetworkSelector()) {
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      FramedConnection<byte[], byte[]> conn =
          new FramedConnection<>(
              network,
              new InetSocketAddress(InetAddress.getLoopbackAddress(), unusedPort),
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                  errorRef.set(e);
                }
              });

      tickUntil(network, () -> errorRef.get() != null);
      assertNotNull(errorRef.get());
      assertTrue(conn.isClosed());
    }
  }

  @Test
  void closeUnblocksWriterAndClosesCleanlyWithCloseTimeout() throws Exception {
    AtomicLong now = new AtomicLong(1_000L);
    try (NetworkSelector network = new NetworkSelector(now::get);
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      server.setReceiveBufferSize(4096);
      AtomicReference<Socket> acceptedRef = new AtomicReference<>();
      Thread acceptThread =
          Thread.ofVirtual()
              .start(() -> {
                try {
                  acceptedRef.set(server.accept());
                } catch (IOException _) {
                  // Server socket closed on cleanup.
                }
              });

      AtomicBoolean clientConnected = new AtomicBoolean();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      FramedConnection<byte[], byte[]> client =
          new FramedConnection<>(
              network,
              new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()),
              RAW_CODEC,
              RAW_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void connected(MessageChannel<byte[], byte[]> conn) {
                  clientConnected.set(true);
                }

                @Override
                public void handle(MessageChannel<byte[], byte[]> conn, byte[] message) {}

                @Override
                public void error(MessageChannel<byte[], byte[]> conn, IOException e) {
                  clientError.set(e);
                }
              });

      try {
        tickUntil(network, () -> clientConnected.get() && acceptedRef.get() != null);
        byte[] maxFrame = new byte[FramedConnection.MAX_FRAME_SIZE];
        for (int i = 0; i < 30; i++) {
          client.send(maxFrame);
        }

        client.close();
        network.tick();
        now.addAndGet(NetworkSelector.CLOSE_TIMEOUT_MILLIS + 1L);
        tickUntil(network, client::isClosed);

        assertNull(clientError.get());
      } finally {
        Socket accepted = acceptedRef.get();
        if (accepted != null) {
          accepted.close();
        }
        acceptThread.join(TimeUnit.SECONDS.toMillis(5));
      }
    }
  }
}
