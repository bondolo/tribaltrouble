package com.oddlabs.router;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.net.TlsConfig;
import com.oddlabs.net.WireFormat;
import com.oddlabs.router.wire.RouterEvent;
import com.oddlabs.router.wire.RouterPacket;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Verifies [Router] handshake validation, timeout enforcement, and TLS configuration.
@Timeout(15)
final class RouterSessionTest {
  private static final int TRANSPORT_MAGIC = 0x54546D66; // "TTmf"
  private static final byte FRAMING_VERSION = 1;
  private static final int PREAMBLE_BYTES = Integer.BYTES + Byte.BYTES + Byte.BYTES + Short.BYTES;

  private static final SerdeMessageCodec<RouterPacket> PACKET_CODEC = new SerdeMessageCodec<>(RouterPacket.class);
  private static final SerdeMessageCodec<RouterEvent> EVENT_CODEC = new SerdeMessageCodec<>(RouterEvent.class);
  private static final SerdeMessageCodec<SerdePayload> PAYLOAD_CODEC = new SerdeMessageCodec<>(SerdePayload.class);

  private static SerdePayload serdePayload(String json) throws IOException {
    return PAYLOAD_CODEC.decode(ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8)));
  }

  private static void tickUntil(NetworkSelector network, Router router, BooleanSupplier condition)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      router.process();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for router condition");
  }

  private static MessageChannel<RouterPacket, RouterEvent> connectClient(
      NetworkSelector network, int port, List<RouterEvent> events, AtomicReference<IOException> errorRef) {
    return new FramedConnection<>(
        network,
        new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
        PACKET_CODEC,
        EVENT_CODEC,
        new MessageChannelHandler<>() {
          @Override
          public void handle(MessageChannel<RouterPacket, RouterEvent> channel, RouterEvent message) {
            events.add(message);
          }

          @Override
          public void error(MessageChannel<RouterPacket, RouterEvent> channel, IOException e) {
            errorRef.set(e);
          }
        });
  }

  @Test
  void rejectsInvalidHandshakeAndPreStartPacketsWithoutCrashingRouter() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, InetAddress.getLoopbackAddress(), 0, Logger.getAnonymousLogger(), null)) {
      SerdePayload payload = serdePayload("{\"type\":\"Chat\",\"text\":\"hi\",\"team\":false}");

      // 1. Gameplay packet before Login
      AtomicReference<IOException> err1 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c1 = connectClient(network, router.getPort(), new ArrayList<>(), err1);
      c1.send(new RouterPacket.Checksum(123));
      tickUntil(network, router, () -> err1.get() != null);
      c1.close();

      // 2. Negative clientId in Login
      AtomicReference<IOException> err2 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c2 = connectClient(network, router.getPort(), new ArrayList<>(), err2);
      c2.send(new RouterPacket.Login(new SessionID(1L), new SessionInfo(2, 60), -1));
      tickUntil(network, router, () -> err2.get() != null);
      c2.close();

      // 3. Invalid SessionInfo (non-positive heartbeat)
      AtomicReference<IOException> err3 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c3 = connectClient(network, router.getPort(), new ArrayList<>(), err3);
      c3.send(new RouterPacket.Login(new SessionID(2L), new SessionInfo(2, 0), 0));
      tickUntil(network, router, () -> err3.get() != null);
      c3.close();

      // 4. Duplicate Login and pre-start RelayGameStatePayload
      AtomicReference<IOException> err4 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c4 = connectClient(network, router.getPort(), new ArrayList<>(), err4);
      c4.send(new RouterPacket.Login(new SessionID(3L), new SessionInfo(2, 60), 0));
      c4.send(new RouterPacket.RelayGameStatePayload(payload));
      tickUntil(network, router, () -> err4.get() != null);
      c4.close();

      AtomicReference<IOException> err5 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c5 = connectClient(network, router.getPort(), new ArrayList<>(), err5);
      c5.send(new RouterPacket.Login(new SessionID(4L), new SessionInfo(2, 60), 0));
      c5.send(new RouterPacket.Login(new SessionID(4L), new SessionInfo(2, 60), 0));
      tickUntil(network, router, () -> err5.get() != null);
      c5.close();

      // 5. Unsupported router protocol version in Login
      List<RouterEvent> events6 = new ArrayList<>();
      AtomicReference<IOException> err6 = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> c6 = connectClient(network, router.getPort(), events6, err6);
      c6.send(new RouterPacket.Login(99, new SessionID(5L), new SessionInfo(2, 60), 0));
      c6.send(new RouterPacket.Checksum(42));
      tickUntil(network, router, () -> err6.get() != null);
      assertEquals(List.of(new RouterEvent.UnsupportedProtocolVersion(RouterPacket.PROTOCOL_VERSION, 99)), events6);
      c6.close();

      // 6. Malformed JSON from raw socket disconnects offending client cleanly
      try (SocketChannel raw =
          SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), router.getPort()))) {
        raw.configureBlocking(false);
        byte[] malformed = "{\"type\":\"Login\",\"sessionId\":{\"id\":1}}".getBytes(StandardCharsets.UTF_8);
        ByteBuffer frame = ByteBuffer.allocate(PREAMBLE_BYTES + Integer.BYTES + malformed.length);
        frame
            .putInt(TRANSPORT_MAGIC)
            .put(FRAMING_VERSION)
            .put((byte) WireFormat.JSON_V1.codecId())
            .putShort((short) WireFormat.JSON_V1.version())
            .putInt(malformed.length)
            .put(malformed)
            .flip();
        long writeDeadline = System.nanoTime() + 5_000_000_000L;
        while (frame.hasRemaining() && System.nanoTime() < writeDeadline) {
          network.tick();
          router.process();
          raw.write(frame);
          if (frame.hasRemaining()) {
            Thread.sleep(1);
          }
        }
        assertEquals(0, frame.remaining(), "Timed out writing malformed frame");
        ByteBuffer readBuf = ByteBuffer.allocate(32);
        long deadline = System.nanoTime() + 5_000_000_000L;
        int read = 0;
        while (read >= 0 && System.nanoTime() < deadline) {
          network.tick();
          router.process();
          readBuf.clear();
          read = raw.read(readBuf);
          if (read == 0) {
            Thread.sleep(1);
          }
        }
        assertEquals(-1, read, "Router should close connection on malformed JSON");
      }
    }
  }

  @Test
  void relaysBroadcastAndTargetedPayloadsAfterSessionStarts() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, InetAddress.getLoopbackAddress(), 0, Logger.getAnonymousLogger(), null)) {
      List<RouterEvent> events0 = new ArrayList<>();
      List<RouterEvent> events1 = new ArrayList<>();
      AtomicReference<IOException> err0 = new AtomicReference<>();
      AtomicReference<IOException> err1 = new AtomicReference<>();

      MessageChannel<RouterPacket, RouterEvent> c0 = connectClient(network, router.getPort(), events0, err0);
      MessageChannel<RouterPacket, RouterEvent> c1 = connectClient(network, router.getPort(), events1, err1);

      SessionID sid = new SessionID(77L);
      SessionInfo info = new SessionInfo(2, 5000);
      c0.send(new RouterPacket.Login(sid, info, 0));
      c1.send(new RouterPacket.Login(sid, info, 1));

      tickUntil(
          network,
          router,
          () ->
              events0.stream().anyMatch(RouterEvent.Start.class::isInstance)
                  && events1.stream().anyMatch(RouterEvent.Start.class::isInstance));

      SerdePayload chat = serdePayload("{\"type\":\"Chat\",\"text\":\"gl hf\",\"team\":false}");
      SerdePayload beacon = serdePayload("{\"type\":\"Beacon\",\"x\":12.0,\"y\":34.0}");

      c0.send(new RouterPacket.RelayBroadcastPayload(chat));
      c0.send(new RouterPacket.RelayTargetPayload(1, beacon));

      tickUntil(
          network,
          router,
          () ->
              events0.stream().anyMatch(e -> e instanceof RouterEvent.ReceivePeerPayload r && r.payload().equals(chat))
                  && events1.stream().filter(RouterEvent.ReceivePeerPayload.class::isInstance).count() == 2);

      assertEquals(
          1,
          events0.stream().filter(RouterEvent.ReceivePeerPayload.class::isInstance).count(),
          "Targeted payload for client 1 must not be echoed to client 0");
      assertTrue(
          events1.stream().anyMatch(e -> e instanceof RouterEvent.ReceivePeerPayload r && r.payload().equals(beacon)));

      c0.close();
      c1.close();
    }
  }

  @Test
  void checksumsPopAgreedRoundsAndKickLaterDesync() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, InetAddress.getLoopbackAddress(), 0, Logger.getAnonymousLogger(), null)) {
      List<RouterEvent> events0 = new ArrayList<>();
      List<RouterEvent> events1 = new ArrayList<>();
      AtomicReference<IOException> err0 = new AtomicReference<>();
      AtomicReference<IOException> err1 = new AtomicReference<>();

      MessageChannel<RouterPacket, RouterEvent> c0 = connectClient(network, router.getPort(), events0, err0);
      MessageChannel<RouterPacket, RouterEvent> c1 = connectClient(network, router.getPort(), events1, err1);

      SessionID sid = new SessionID(88L);
      SessionInfo info = new SessionInfo(2, 5000);
      c0.send(new RouterPacket.Login(sid, info, 0));
      c1.send(new RouterPacket.Login(sid, info, 1));

      tickUntil(
          network,
          router,
          () ->
              events0.stream().anyMatch(RouterEvent.Start.class::isInstance)
                  && events1.stream().anyMatch(RouterEvent.Start.class::isInstance));

      // Round 1: both clients agree on checksum 111
      c0.send(new RouterPacket.Checksum(111));
      c1.send(new RouterPacket.Checksum(111));
      for (int i = 0; i < 20; i++) {
        network.tick();
        router.process();
        Thread.sleep(1);
      }
      assertNull(err0.get());
      assertNull(err1.get());
      assertFalse(events0.stream().anyMatch(RouterEvent.PlayerDisconnected.class::isInstance));
      assertFalse(events1.stream().anyMatch(RouterEvent.PlayerDisconnected.class::isInstance));

      // Round 2: mismatching checksums must detect desync and kick one client
      c0.send(new RouterPacket.Checksum(222));
      c1.send(new RouterPacket.Checksum(333));
      tickUntil(
          network,
          router,
          () ->
              (err0.get() != null
                      && events1.stream()
                          .anyMatch(e -> e instanceof RouterEvent.PlayerDisconnected pd && pd.checksumError()))
                  || (err1.get() != null
                      && events0.stream()
                          .anyMatch(e -> e instanceof RouterEvent.PlayerDisconnected pd && pd.checksumError())));

      c0.close();
      c1.close();
    }
  }

  @Test
  void timesOutUnauthenticatedClientButKeepsLoggedInClient() throws Exception {
    AtomicLong now = new AtomicLong(1_000L);
    try (NetworkSelector network = new NetworkSelector(now::get);
        Router router = new Router(network, InetAddress.getLoopbackAddress(), 0, Logger.getAnonymousLogger(), null)) {
      AtomicReference<IOException> errIdle = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> idle =
          connectClient(network, router.getPort(), new ArrayList<>(), errIdle);

      tickUntil(network, router, () -> router.getNextTimeout() > 0);
      assertEquals(Router.HANDSHAKE_TIMEOUT_MILLIS, router.getNextTimeout());

      now.addAndGet(Router.HANDSHAKE_TIMEOUT_MILLIS - 1);
      router.process();
      network.tick();
      assertNull(errIdle.get());
      assertEquals(1L, router.getNextTimeout());

      now.addAndGet(1);
      tickUntil(network, router, () -> errIdle.get() != null);
      assertEquals(0L, router.getNextTimeout());

      AtomicReference<IOException> errLoggedIn = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> loggedIn =
          connectClient(network, router.getPort(), new ArrayList<>(), errLoggedIn);

      tickUntil(network, router, () -> router.getNextTimeout() > 0);
      loggedIn.send(new RouterPacket.Login(new SessionID(99L), new SessionInfo(2, 5000), 0));
      tickUntil(network, router, () -> router.getNextTimeout() == 0);

      now.addAndGet(Router.HANDSHAKE_TIMEOUT_MILLIS + 1_000L);
      for (int i = 0; i < 10; i++) {
        router.process();
        network.tick();
        Thread.sleep(1);
      }
      assertNull(errLoggedIn.get());

      idle.close();
      loggedIn.close();
    }
  }

  @Test
  void loopbackRouterSupportsExplicitTlsConfig() throws Exception {
    char[] password = "tribal-trouble-test".toCharArray();
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    try (InputStream input = RouterSessionTest.class.getResourceAsStream("/com/oddlabs/net/tls-test-keystore.p12")) {
      assertNotNull(input);
      keyStore.load(input, password);
    }
    KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyManagerFactory.init(keyStore, password);
    SSLContext serverContext = SSLContext.getInstance("TLS");
    serverContext.init(keyManagerFactory.getKeyManagers(), null, new SecureRandom());

    KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
    trustStore.load(null, password);
    trustStore.setCertificateEntry("test-server", keyStore.getCertificate("tls-test"));
    TrustManagerFactory trustManagerFactory =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    trustManagerFactory.init(trustStore);
    SSLContext clientContext = SSLContext.getInstance("TLS");
    clientContext.init(null, trustManagerFactory.getTrustManagers(), new SecureRandom());

    InetAddress loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
    try (NetworkSelector serverNetwork = new NetworkSelector();
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext));
        Router router =
            new Router(serverNetwork, loopback, 0, Logger.getAnonymousLogger(), null, TlsConfig.from(serverContext))) {
      List<RouterEvent> events = new ArrayList<>();
      AtomicReference<IOException> errorRef = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> client =
          new FramedConnection<>(
              clientNetwork,
              new InetSocketAddress(loopback, router.getPort()),
              PACKET_CODEC,
              EVENT_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(MessageChannel<RouterPacket, RouterEvent> channel, RouterEvent message) {
                  events.add(message);
                }

                @Override
                public void error(MessageChannel<RouterPacket, RouterEvent> channel, IOException e) {
                  errorRef.set(e);
                }
              });
      client.send(new RouterPacket.Login(new SessionID(99L), new SessionInfo(1, 60), 0));

      long deadline = System.nanoTime() + 5_000_000_000L;
      while (events.isEmpty() && errorRef.get() == null && System.nanoTime() < deadline) {
        clientNetwork.tick();
        serverNetwork.tick();
        router.process();
        Thread.sleep(1);
      }

      assertNull(errorRef.get());
      assertEquals(1, events.size());
      assertInstanceOf(RouterEvent.Start.class, events.getFirst());
      client.close();
    }
  }

  @Test
  void preAuthPerIpLimitRejectsAndReleasesCapacityOnDisconnectAndLogin() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, loopback, 0, Logger.getAnonymousLogger(), null, null, 4, 1)) {
      AtomicReference<IOException> firstErr = new AtomicReference<>();
      AtomicReference<IOException> rejectedErr = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> first =
          connectClient(network, router.getPort(), new ArrayList<>(), firstErr);
      tickUntil(network, router, () -> router.preAuthClientCount() == 1);

      MessageChannel<RouterPacket, RouterEvent> rejected =
          connectClient(network, router.getPort(), new ArrayList<>(), rejectedErr);
      tickUntil(network, router, () -> rejectedErr.get() != null);
      assertEquals(1, router.preAuthClientCount());
      assertNull(firstErr.get());

      // Logging in frees the pre-auth slot while keeping the session open
      first.send(new RouterPacket.Login(new SessionID(101L), new SessionInfo(1, 60), 0));
      tickUntil(network, router, () -> router.preAuthClientCount() == 0);

      AtomicReference<IOException> replacementErr = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> replacement =
          connectClient(network, router.getPort(), new ArrayList<>(), replacementErr);
      tickUntil(network, router, () -> router.preAuthClientCount() == 1);
      assertNull(replacementErr.get());

      // Disconnecting before login also frees the pre-auth slot
      replacement.close();
      tickUntil(network, router, () -> router.preAuthClientCount() == 0);

      first.close();
    }
  }

  @Test
  void preAuthGlobalLimitRejectsAndReleasesCapacityOnDisconnect() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, loopback, 0, Logger.getAnonymousLogger(), null, null, 1, 4)) {
      AtomicReference<IOException> rejectedErr = new AtomicReference<>();
      MessageChannel<RouterPacket, RouterEvent> first =
          connectClient(network, router.getPort(), new ArrayList<>(), new AtomicReference<>());
      tickUntil(network, router, () -> router.preAuthClientCount() == 1);

      connectClient(network, router.getPort(), new ArrayList<>(), rejectedErr);
      tickUntil(network, router, () -> rejectedErr.get() != null);
      assertEquals(1, router.preAuthClientCount());

      first.close();
      tickUntil(network, router, () -> router.preAuthClientCount() == 0);
    }
  }

  @Test
  void preAuthLimitWarningIsRateLimited() throws Exception {
    Logger isolatedLogger = Logger.getAnonymousLogger();
    isolatedLogger.setUseParentHandlers(false);
    isolatedLogger.setLevel(Level.ALL);
    AtomicInteger warnings = new AtomicInteger();
    Handler countingHandler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            if (record.getLevel().equals(Level.WARNING)) {
              warnings.incrementAndGet();
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    isolatedLogger.addHandler(countingHandler);

    InetAddress loopback = InetAddress.getLoopbackAddress();
    try (NetworkSelector network = new NetworkSelector();
        Router router = new Router(network, loopback, 0, isolatedLogger, null, null, 8, 1)) {
      MessageChannel<RouterPacket, RouterEvent> first =
          connectClient(network, router.getPort(), new ArrayList<>(), new AtomicReference<>());
      tickUntil(network, router, () -> router.preAuthClientCount() == 1);

      AtomicReference<IOException> err1 = new AtomicReference<>();
      AtomicReference<IOException> err2 = new AtomicReference<>();
      AtomicReference<IOException> err3 = new AtomicReference<>();
      connectClient(network, router.getPort(), new ArrayList<>(), err1);
      connectClient(network, router.getPort(), new ArrayList<>(), err2);
      connectClient(network, router.getPort(), new ArrayList<>(), err3);
      tickUntil(network, router, () -> err1.get() != null && err2.get() != null && err3.get() != null);

      assertEquals(1, warnings.get());
      first.close();
    } finally {
      isolatedLogger.removeHandler(countingHandler);
    }
  }
}
