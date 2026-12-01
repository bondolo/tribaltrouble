package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.util.ByteBufferOutputStream;
import io.micronaut.core.type.Argument;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/// Reusable contract test suite verifying buffer, payload, and [FramedConnection] round-tripping across codecs.
@NullMarked
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(15)
public abstract class MessageCodecContractTest<M> {
  private static final long IO_TIMEOUT_NANOS = 5_000_000_000L;

  protected abstract Class<M> messageType();

  protected Argument<M> messageArgument() {
    return Argument.of(messageType());
  }

  protected abstract List<M> sampleMessages();

  protected Stream<MessageCodec<M>> codecs() {
    return Stream.of(new SerdeMessageCodec<>(messageArgument()));
  }

  protected List<byte[]> invalidPayloads(WireFormat format) {
    return List.of();
  }

  protected static List<byte[]> utf8Payloads(String... payloads) {
    return Arrays.stream(payloads).map(s -> s.getBytes(StandardCharsets.UTF_8)).toList();
  }

  private static void collectLeafSubtypes(Class<?> type, Set<Class<?>> leaves) {
    Class<?>[] permitted = type.getPermittedSubclasses();
    if (permitted == null || permitted.length == 0) {
      leaves.add(type);
      return;
    }
    for (Class<?> child : permitted) {
      collectLeafSubtypes(child, leaves);
    }
  }

  private static void tickUntil(NetworkSelector network, BooleanSupplier condition) throws InterruptedException {
    long deadline = System.nanoTime() + IO_TIMEOUT_NANOS;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for network condition");
  }

  @Test
  void sampleMessagesCoverAllPermittedSubclasses() {
    List<M> samples = sampleMessages();
    assertFalse(samples.isEmpty(), "sampleMessages() must not be empty");
    if (!messageType().isSealed()) {
      return;
    }
    Set<Class<?>> leaves = new HashSet<>();
    collectLeafSubtypes(messageType(), leaves);
    for (Class<?> leaf : leaves) {
      assertTrue(
          samples.stream().anyMatch(leaf::isInstance),
          "Missing sample instance for permitted subtype: " + leaf.getSimpleName());
    }
  }

  @ParameterizedTest
  @MethodSource("codecs")
  void allSamplesRoundTripThroughBuffersAndSerdePayload(MessageCodec<M> codec) throws IOException {
    assertNotNull(codec.format(), "WireFormat must not be null");
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);
    for (M sample : sampleMessages()) {
      out.reset();
      codec.encode(sample, out);
      ByteBuffer encoded = out.buffer();
      encoded.flip();
      byte[] wireBytes = new byte[encoded.remaining()];
      encoded.get(wireBytes);

      ByteBuffer heapSlice = ByteBuffer.allocate(wireBytes.length + 8);
      heapSlice.position(4);
      heapSlice.put(wireBytes);
      heapSlice.limit(4 + wireBytes.length);
      heapSlice.position(4);
      assertEquals(sample, codec.decode(heapSlice));

      ByteBuffer direct = ByteBuffer.allocateDirect(wireBytes.length);
      direct.put(wireBytes);
      direct.flip();
      assertEquals(sample, codec.decode(direct));

      assertNotNull(codec.encodeMessage(sample));

      if (codec instanceof SerdeMessageCodec<M> serdeCodec) {
        SerdePayload payload = serdeCodec.encodePayload(sample);
        assertEquals(sample, serdeCodec.decodePayload(payload));
      }
    }
  }

  @ParameterizedTest
  @MethodSource("codecs")
  void allSamplesRoundTripOverFramedConnection(MessageCodec<M> codec) throws Exception {
    List<M> samples = sampleMessages();
    List<M> expected = new ArrayList<>(samples.size() * 2);
    Deque<M> received = new ArrayDeque<>(samples.size() * 2);
    AtomicReference<IOException> serverError = new AtomicReference<>();
    AtomicReference<IOException> clientError = new AtomicReference<>();
    AtomicReference<MessageChannel<M, M>> serverChannelRef = new AtomicReference<>();

    try (NetworkSelector network = new NetworkSelector(new NotDeterministic());
        SocketConnectionListener listener =
            new SocketConnectionListener(
                network,
                InetAddress.getLoopbackAddress(),
                0,
                new ConnectionListenerInterface<>() {
                  @Override
                  public void incomingConnection(ConnectionListener connListener, InetAddress remoteAddress) {
                    serverChannelRef.set(
                        ((SocketConnectionListener) connListener)
                            .acceptFramedConnection(
                                codec,
                                codec,
                                new MessageChannelHandler<>() {
                                  @Override
                                  public void handle(MessageChannel<M, M> channel, M message) {
                                    received.add(message);
                                  }

                                  @Override
                                  public void error(MessageChannel<M, M> channel, IOException e) {
                                    serverError.set(e);
                                  }
                                }));
                  }

                  @Override
                  public void error(ConnectionListener connListener, IOException e) {
                    serverError.set(e);
                  }
                })) {
      MessageChannel<M, M> clientChannel =
          new FramedConnection<>(
              network,
              new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getPort()),
              codec,
              codec,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<M, M> channel, M message) {}

                @Override
                public void error(MessageChannel<M, M> channel, IOException e) {
                  clientError.set(e);
                }
              });
      try {
        for (M sample : samples) {
          expected.add(sample);
          clientChannel.send(sample);
          expected.add(sample);
          clientChannel.send(codec.encodeMessage(sample));
        }
        tickUntil(
            network,
            () -> received.size() == expected.size() || serverError.get() != null || clientError.get() != null);
        assertNull(clientError.get(), "Unexpected client error");
        assertNull(serverError.get(), "Unexpected server error");
        assertEquals(expected, new ArrayList<>(received));
      } finally {
        clientChannel.close();
        MessageChannel<M, M> serverChannel = serverChannelRef.get();
        if (serverChannel != null) {
          serverChannel.close();
        }
      }
    }
  }

  @ParameterizedTest
  @MethodSource("codecs")
  void emptyAndTruncatedPayloadsThrowIOException(MessageCodec<M> codec) throws IOException {
    assertThrows(IOException.class, () -> codec.decode(ByteBuffer.allocate(0)));

    M first = sampleMessages().getFirst();
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);
    codec.encode(first, out);
    byte[] bytes = out.toByteArray();
    if (bytes.length > 1) {
      ByteBuffer truncated = ByteBuffer.wrap(Arrays.copyOf(bytes, Math.max(1, bytes.length / 2)));
      assertThrows(IOException.class, () -> codec.decode(truncated));
    }
  }

  @ParameterizedTest
  @MethodSource("codecs")
  void invalidPayloadsThrowIOException(MessageCodec<M> codec) {
    for (byte[] payload : invalidPayloads(codec.format())) {
      assertThrows(
          IOException.class,
          () -> codec.decode(ByteBuffer.wrap(payload)),
          "Expected IOException for invalid payload under " + codec.format());
    }
  }
}
