package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Verifies TLS 1.3 framing and strict peer certificate validation.
@Timeout(15)
final class FramedConnectionTlsTest {
  private static final char[] KEYSTORE_PASSWORD = "tribal-trouble-test".toCharArray();
  private static final String KEYSTORE_RESOURCE = "/com/oddlabs/net/tls-test-keystore.p12";
  private static final MessageCodec<byte[]> RAW_CODEC =
      new MessageCodec<>() {
        @Override
        public WireFormat format() {
          return WireFormat.RAW_V1;
        }

        @Override
        public void encode(byte[] message, OutputStream out) throws IOException {
          out.write(message);
        }

        @Override
        public byte[] decode(ByteBuffer in) {
          byte[] bytes = new byte[in.remaining()];
          in.get(bytes);
          return bytes;
        }
      };

  @Test
  void tls13FramedMessagesRoundTripWithExplicitlyTrustedSelfSignedCertificate() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicInteger serverClosed = new AtomicInteger();
      AtomicInteger clientClosed = new AtomicInteger();
      AtomicReference<IOException> serverError = new AtomicReference<>();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      List<byte[]> received = new ArrayList<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  listener.acceptFramedConnection(
                      RAW_CODEC,
                      RAW_CODEC,
                      new MessageChannelHandler<>() {
                        @Override
                        public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                          received.add(message);
                        }

                        @Override
                        public void connected(MessageChannel<byte[], byte[]> channel) {
                          serverConnected.incrementAndGet();
                        }

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                          serverError.set(e);
                        }

                        @Override
                        public void closed(MessageChannel<byte[], byte[]> channel) {
                          serverClosed.incrementAndGet();
                        }
                      });
                }
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                clientNetwork,
                new InetSocketAddress(loopback, listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                    clientError.set(e);
                  }

                  @Override
                  public void closed(MessageChannel<byte[], byte[]> channel) {
                    clientClosed.incrementAndGet();
                  }
                });
        tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverConnected.get() == 1);

        byte[] payload = new byte[FramedConnection.MAX_FRAME_SIZE];
        Arrays.fill(payload, (byte) 42);
        client.send(payload);
        tickUntil(clientNetwork, serverNetwork, () -> !received.isEmpty());

        assertArrayEquals(payload, received.getFirst());
        client.close();
        tickUntil(clientNetwork, serverNetwork, () -> serverClosed.get() == 1 && client.isClosed());
        assertEquals(1, serverClosed.get());
        assertEquals(0, clientClosed.get());
        assertNull(serverError.get());
        assertNull(clientError.get());
      }
    }
  }

  @Test
  void loopbackConnectionCanExplicitlyDisableSelectorTls() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      List<byte[]> received = new ArrayList<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  listener.acceptFramedConnection(
                      RAW_CODEC,
                      RAW_CODEC,
                      new MessageChannelHandler<>() {
                        @Override
                        public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                          received.add(message);
                        }

                        @Override
                        public void connected(MessageChannel<byte[], byte[]> channel) {
                          serverConnected.incrementAndGet();
                        }

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                          throw new AssertionError(e);
                        }
                      },
                      null);
                }
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                clientNetwork,
                new InetSocketAddress(loopback, listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                    throw new AssertionError(e);
                  }
                },
                null);
        tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverConnected.get() == 1);
        client.send(new byte[] {1, 2, 3});
        tickUntil(clientNetwork, serverNetwork, () -> received.size() == 1);

        assertArrayEquals(new byte[] {1, 2, 3}, received.getFirst());
        client.close();
      }
    }
  }

  @Test
  void tlsTruncatedMidFrameEofDeliversError() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext))) {
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicReference<IOException> serverError = new AtomicReference<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  listener.acceptFramedConnection(
                      RAW_CODEC,
                      RAW_CODEC,
                      new MessageChannelHandler<>() {
                        @Override
                        public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                        @Override
                        public void connected(MessageChannel<byte[], byte[]> channel) {
                          serverConnected.incrementAndGet();
                        }

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                          serverError.set(e);
                        }
                      });
                }
              })) {
        AtomicReference<Throwable> clientFailure = new AtomicReference<>();
        Thread clientThread =
            Thread.ofVirtual()
                .start(() -> {
                  try (Socket raw = new Socket()) {
                    raw.setSoTimeout(5_000);
                    raw.connect(new InetSocketAddress(loopback, listener.getPort()), 5_000);
                    SSLSocket ssl =
                        TlsConfig.from(clientContext)
                            .createClientSocket(raw, loopback.getHostAddress(), listener.getPort());
                    ssl.startHandshake();
                    DataOutputStream out = new DataOutputStream(ssl.getOutputStream());
                    out.writeInt(FramedConnection.PROTOCOL_MAGIC);
                    out.writeByte(FramedConnection.FRAMING_VERSION);
                    out.writeByte(RAW_CODEC.format().codecId());
                    out.writeShort(RAW_CODEC.format().version());
                    out.writeInt(64);
                    out.write(new byte[] {1, 2, 3, 4});
                    out.flush();
                  } catch (Throwable t) {
                    clientFailure.set(t);
                  }
                });
        tickUntil(serverNetwork, () -> serverError.get() != null);
        clientThread.join(TimeUnit.SECONDS.toMillis(5));
        assertTrue(!clientThread.isAlive(), "Client thread did not finish");
        assertNull(clientFailure.get());
        assertEquals(1, serverConnected.get());
        assertNotNull(serverError.get());
      }
    }
  }

  @Test
  void selfSignedCertificateIsRejectedWhenNotTrusted() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(false);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicReference<IOException> clientError = new AtomicReference<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  listener.acceptFramedConnection(
                      RAW_CODEC,
                      RAW_CODEC,
                      new MessageChannelHandler<>() {
                        @Override
                        public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
                      });
                }
              })) {
        new FramedConnection<>(
            clientNetwork,
            new InetSocketAddress(loopback, listener.getPort()),
            RAW_CODEC,
            RAW_CODEC,
            new MessageChannelHandler<>() {
              @Override
              public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

              @Override
              public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                clientError.set(e);
              }
            });
        tickUntil(clientNetwork, serverNetwork, () -> clientError.get() != null);
        assertNotNull(clientError.get());
      }
    }
  }

  @Test
  void trustedCertificateForDifferentHostnameIsRejected() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicReference<IOException> clientError = new AtomicReference<>();
      InetAddress mismatchedHost = InetAddress.getByAddress("wrong.example", new byte[] {127, 0, 0, 1});
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(mismatchedHost, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  listener.acceptFramedConnection(
                      RAW_CODEC,
                      RAW_CODEC,
                      new MessageChannelHandler<>() {
                        @Override
                        public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
                      });
                }
              })) {
        new FramedConnection<>(
            clientNetwork,
            new InetSocketAddress(mismatchedHost, listener.getPort()),
            RAW_CODEC,
            RAW_CODEC,
            new MessageChannelHandler<>() {
              @Override
              public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

              @Override
              public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                clientError.set(e);
              }
            });
        tickUntil(clientNetwork, serverNetwork, () -> clientError.get() != null);
        assertNotNull(clientError.get());
      }
    }
  }

  @Test
  void plaintextFramedPreambleIsRejectedByTlsListener() throws Exception {
    SSLContext serverContext = serverContext();
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext))) {
      AtomicReference<IOException> serverError = new AtomicReference<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
              new SocketConnectionListener(
                  serverNetwork,
                  new InetSocketAddress(loopback, 0),
                  new ConnectionListenerInterface() {
                    @Override
                    public void error(SocketConnectionListener listener, IOException e) {
                      throw new AssertionError(e);
                    }

                    @Override
                    public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                      listener.acceptFramedConnection(
                          RAW_CODEC,
                          RAW_CODEC,
                          new MessageChannelHandler<>() {
                            @Override
                            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                            @Override
                            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                              serverError.set(e);
                            }
                          });
                    }
                  });
          Socket plaintext = new Socket(loopback, listener.getPort())) {
        ByteBuffer preamble = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE);
        FramedConnection.writePreamble(preamble, WireFormat.RAW_V1);
        plaintext.getOutputStream().write(preamble.array());
        plaintext.getOutputStream().flush();
        tickUntil(serverNetwork, () -> serverError.get() != null);
        assertNotNull(serverError.get());
      }
    }
  }

  @Test
  void localCloseDrainsInFlightPeerDataWithoutOverflowOrCallbacks() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicReference<MessageChannel<byte[], byte[]>> serverChannel = new AtomicReference<>();
      AtomicInteger serverClosed = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicInteger clientClosed = new AtomicInteger();
      AtomicReference<IOException> serverError = new AtomicReference<>();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      AtomicBoolean serverDrained = new AtomicBoolean();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  serverChannel.set(
                      listener.acceptFramedConnection(
                          RAW_CODEC,
                          RAW_CODEC,
                          new MessageChannelHandler<>() {
                            @Override
                            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                            @Override
                            public void writeBufferDrained(MessageChannel<byte[], byte[]> channel) {
                              serverDrained.set(true);
                            }

                            @Override
                            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                              serverError.set(e);
                            }

                            @Override
                            public void closed(MessageChannel<byte[], byte[]> channel) {
                              serverClosed.incrementAndGet();
                            }
                          }));
                }
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                clientNetwork,
                new InetSocketAddress(loopback, listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                    clientError.set(e);
                  }

                  @Override
                  public void closed(MessageChannel<byte[], byte[]> channel) {
                    clientClosed.incrementAndGet();
                  }
                });
        tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverChannel.get() != null);

        byte[] largeChunk = new byte[49_152];
        Arrays.fill(largeChunk, (byte) 7);
        serverDrained.set(false);
        for (int i = 0; i < 4; i++) {
          serverChannel.get().send(largeChunk);
        }
        tickUntil(serverNetwork, serverDrained::get);

        client.close();
        tickUntil(clientNetwork, serverNetwork, () -> serverClosed.get() == 1 && client.isClosed());

        assertEquals(0, clientClosed.get());
        assertNull(clientError.get());
        assertNull(serverError.get());
      }
    }
  }

  @Test
  void localCloseSuppressesErrorOnPeerTruncatedEof() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicReference<MessageChannel<byte[], byte[]>> serverChannel = new AtomicReference<>();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicInteger clientClosed = new AtomicInteger();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  serverChannel.set(
                      listener.acceptFramedConnection(
                          RAW_CODEC,
                          RAW_CODEC,
                          new MessageChannelHandler<>() {
                            @Override
                            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                            @Override
                            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
                          }));
                }
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                clientNetwork,
                new InetSocketAddress(loopback, listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {}

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                    clientError.set(e);
                  }

                  @Override
                  public void closed(MessageChannel<byte[], byte[]> channel) {
                    clientClosed.incrementAndGet();
                  }
                });
        tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverChannel.get() != null);

        client.close();
        ((FramedConnection<?, ?>) serverChannel.get()).abortSocketForTest();
        tickUntil(clientNetwork, client::isClosed);

        assertEquals(0, clientClosed.get());
        assertNull(clientError.get());
      }
    }
  }

  @Test
  void tlsLargeBidirectionalBurstPreservesAllMessages() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext))) {
      AtomicReference<MessageChannel<byte[], byte[]>> serverChannel = new AtomicReference<>();
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicBoolean clientDrained = new AtomicBoolean();
      AtomicBoolean serverDrained = new AtomicBoolean();
      AtomicReference<IOException> serverError = new AtomicReference<>();
      AtomicReference<IOException> clientError = new AtomicReference<>();
      List<byte[]> serverReceived = new ArrayList<>();
      List<byte[]> clientReceived = new ArrayList<>();
      InetAddress loopback = loopbackAddress();
      try (SocketConnectionListener listener =
          new SocketConnectionListener(
              serverNetwork,
              new InetSocketAddress(loopback, 0),
              new ConnectionListenerInterface() {
                @Override
                public void error(SocketConnectionListener listener, IOException e) {
                  throw new AssertionError(e);
                }

                @Override
                public void incomingConnection(SocketConnectionListener listener, InetAddress address) {
                  serverChannel.set(
                      listener.acceptFramedConnection(
                          RAW_CODEC,
                          RAW_CODEC,
                          new MessageChannelHandler<>() {
                            @Override
                            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                              serverReceived.add(message);
                            }

                            @Override
                            public void connected(MessageChannel<byte[], byte[]> channel) {
                              serverConnected.incrementAndGet();
                            }

                            @Override
                            public void writeBufferDrained(MessageChannel<byte[], byte[]> channel) {
                              serverDrained.set(true);
                            }

                            @Override
                            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                              serverError.set(e);
                            }
                          }));
                }
              })) {
        FramedConnection<byte[], byte[]> client =
            new FramedConnection<>(
                clientNetwork,
                new InetSocketAddress(loopback, listener.getPort()),
                RAW_CODEC,
                RAW_CODEC,
                new MessageChannelHandler<>() {
                  @Override
                  public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                    clientReceived.add(message);
                  }

                  @Override
                  public void connected(MessageChannel<byte[], byte[]> channel) {
                    clientConnected.incrementAndGet();
                  }

                  @Override
                  public void writeBufferDrained(MessageChannel<byte[], byte[]> channel) {
                    clientDrained.set(true);
                  }

                  @Override
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                    clientError.set(e);
                  }
                });
        tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverConnected.get() == 1);

        int frameCount = 12;
        List<byte[]> expectedToServer = new ArrayList<>(frameCount);
        List<byte[]> expectedToClient = new ArrayList<>(frameCount);
        for (int i = 0; i < frameCount; i++) {
          byte[] clientChunk = new byte[32_768];
          Arrays.fill(clientChunk, (byte) (i + 1));
          expectedToServer.add(clientChunk);
          client.send(clientChunk);

          byte[] serverChunk = new byte[32_768];
          Arrays.fill(serverChunk, (byte) (100 + i));
          expectedToClient.add(serverChunk);
          serverChannel.get().send(serverChunk);
        }
        tickUntil(
            clientNetwork,
            serverNetwork,
            () ->
                serverReceived.size() == frameCount
                    && clientReceived.size() == frameCount
                    && clientDrained.get()
                    && serverDrained.get());

        assertNull(clientError.get());
        assertNull(serverError.get());
        for (int i = 0; i < frameCount; i++) {
          assertArrayEquals(expectedToServer.get(i), serverReceived.get(i));
          assertArrayEquals(expectedToClient.get(i), clientReceived.get(i));
        }
        client.close();
      }
    }
  }

  private static SSLContext serverContext() throws Exception {
    KeyStore keyStore = loadTestKeyStore();
    KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD);
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(keyManagerFactory.getKeyManagers(), null, new SecureRandom());
    return context;
  }

  private static SSLContext clientContext(boolean trustTestCertificate) throws Exception {
    TrustManagerFactory trustManagerFactory =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    if (trustTestCertificate) {
      KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
      trustStore.load(null, KEYSTORE_PASSWORD);
      trustStore.setCertificateEntry("test-server", loadTestKeyStore().getCertificate("tls-test"));
      trustManagerFactory.init(trustStore);
    } else {
      trustManagerFactory.init((KeyStore) null);
    }
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(null, trustManagerFactory.getTrustManagers(), new SecureRandom());
    return context;
  }

  private static KeyStore loadTestKeyStore() throws Exception {
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    try (InputStream input = FramedConnectionTlsTest.class.getResourceAsStream(KEYSTORE_RESOURCE)) {
      assertNotNull(input);
      keyStore.load(input, KEYSTORE_PASSWORD);
    }
    return keyStore;
  }

  private static InetAddress loopbackAddress() throws UnknownHostException {
    return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
  }

  private static void tickUntil(NetworkSelector clientNetwork, NetworkSelector serverNetwork, BooleanSupplier condition)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      clientNetwork.tick();
      serverNetwork.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for TLS connection state");
  }

  private static void tickUntil(NetworkSelector network, BooleanSupplier condition)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for TLS connection state");
  }
}
