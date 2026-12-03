package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.LoadDeterministic;
import com.oddlabs.event.NotDeterministic;
import com.oddlabs.event.SaveDeterministic;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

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
  void systemDefaultClientEngineUsesOnlyTls13AndVerifiesHostname() throws Exception {
    var engine = TlsConfig.systemDefault().createClientEngine("localhost", 443);

    assertArrayEquals(new String[] {"TLSv1.3"}, engine.getEnabledProtocols());
    assertEquals("HTTPS", engine.getSSLParameters().getEndpointIdentificationAlgorithm());
  }

  @Test
  void tls13FramedMessagesRoundTripWithExplicitlyTrustedSelfSignedCertificate() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
        tickUntil(clientNetwork, serverNetwork, () -> serverClosed.get() == 1 && isClosed(client));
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
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
  void tlsTruncatedEofWithoutCloseNotifyIsRejected() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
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
                  public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
                });
        try {
          tickUntil(clientNetwork, serverNetwork, () -> clientConnected.get() == 1 && serverConnected.get() == 1);

          Field keyField = FramedConnection.class.getDeclaredField("key");
          keyField.setAccessible(true);
          SelectionKey key = (SelectionKey) keyField.get(client);
          ((SocketChannel) key.channel()).shutdownOutput();

          tickUntil(clientNetwork, serverNetwork, () -> serverError.get() != null);
          assertTrue(serverError.get() instanceof SSLException);
          assertEquals("TLS peer closed without close_notify", serverError.get().getMessage());
        } finally {
          client.close();
        }
      }
    }
  }

  @Test
  void fullEncryptedInputIsRejectedWithoutGrowingBeyondTlsRecordLimit() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext(true)));
        ServerSocketChannel listener = ServerSocketChannel.open()) {
      listener.bind(new InetSocketAddress(loopbackAddress(), 0));
      FramedConnection<byte[], byte[]> connection =
          new FramedConnection<>(network, listener.getLocalAddress(), RAW_CODEC, RAW_CODEC, null);
      network.tick();
      try (SocketChannel sender = listener.accept()) {
        network.tick();
        Field keyField = FramedConnection.class.getDeclaredField("key");
        keyField.setAccessible(true);
        SelectionKey key = (SelectionKey) keyField.get(connection);
        SocketChannel receiver = (SocketChannel) key.channel();

        try {
          Field encryptedInputField = FramedConnection.class.getDeclaredField("tlsEncryptedInput");
          encryptedInputField.setAccessible(true);
          ByteBuffer encryptedInput = (ByteBuffer) encryptedInputField.get(connection);
          byte[] bufferedBytes = new byte[encryptedInput.capacity()];
          Arrays.fill(bufferedBytes, (byte) 42);
          encryptedInput.clear();
          encryptedInput.put(bufferedBytes);
          encryptedInput.flip();

          Method readTlsNetwork = FramedConnection.class.getDeclaredMethod("readTlsNetwork", SocketChannel.class);
          readTlsNetwork.setAccessible(true);
          assertEquals(1, sender.write(ByteBuffer.wrap(new byte[] {1})));
          InvocationTargetException failure =
              assertThrows(InvocationTargetException.class, () -> readTlsNetwork.invoke(connection, receiver));

          assertInstanceOf(SSLException.class, failure.getCause());
          assertEquals(encryptedInput.capacity(), ((ByteBuffer) encryptedInputField.get(connection)).capacity());
        } finally {
          connection.close();
        }
      }
    }
  }

  @Test
  void selfSignedCertificateIsRejectedWhenNotTrusted() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(false);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext))) {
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
          SocketChannel plaintext = SocketChannel.open(new InetSocketAddress(loopback, listener.getPort()))) {
        ByteBuffer preamble = ByteBuffer.allocate(FramedConnection.PREAMBLE_SIZE);
        FramedConnection.writePreamble(preamble, WireFormat.RAW_V1);
        preamble.flip();
        while (preamble.hasRemaining()) {
          plaintext.write(preamble);
        }
        tickUntil(serverNetwork, () -> serverError.get() != null);
        assertNotNull(serverError.get());
      }
    }
  }

  @Test
  void localCloseDrainsInFlightPeerDataWithoutOverflowOrCallbacks() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
        tickUntil(clientNetwork, serverNetwork, () -> serverClosed.get() == 1 && isClosed(client));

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
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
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
        SelectionKey serverKey = getKey((FramedConnection<?, ?>) serverChannel.get());
        assertNotNull(serverKey);
        serverKey.channel().close();
        tickUntil(clientNetwork, () -> isClosed(client));

        assertEquals(0, clientClosed.get());
        assertNull(clientError.get());
      }
    }
  }

  @Test
  void tlsShutdownTimeoutClosesCleanlyWithoutError() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    AtomicLong clock = new AtomicLong(1_000L);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork =
            new NetworkSelector(new NotDeterministic(), clock::get, TlsConfig.from(clientContext))) {
      AtomicInteger serverConnected = new AtomicInteger();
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
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {}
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

        client.close();
        clientNetwork.tick();
        assertFalse(isClosed(client));

        clock.addAndGet(NetworkSelector.TLS_SHUTDOWN_TIMEOUT_MILLIS);
        clientNetwork.tick();

        assertTrue(isClosed(client));
        assertNull(getKey(client));
        assertNull(clientError.get());
        assertEquals(0, clientClosed.get());
      }
    }
  }

  @Test
  void tlsLargeBurstAndPostHandshakeKeyUpdatePreserveMessages() throws Exception {
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(clientContext))) {
      AtomicReference<MessageChannel<byte[], byte[]>> serverChannel = new AtomicReference<>();
      AtomicInteger serverConnected = new AtomicInteger();
      AtomicInteger clientConnected = new AtomicInteger();
      AtomicBoolean clientDrained = new AtomicBoolean();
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
                  serverChannel.set(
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
        List<byte[]> expected = new ArrayList<>(frameCount);
        clientDrained.set(false);
        for (int i = 0; i < frameCount; i++) {
          byte[] chunk = new byte[32_768];
          Arrays.fill(chunk, (byte) (i + 1));
          expected.add(chunk);
          client.send(chunk);
          if (i == 4) {
            clientNetwork.tick();
            getTlsEngine((FramedConnection<?, ?>) serverChannel.get()).beginHandshake();
            getTlsEngine(client).beginHandshake();
          }
        }
        tickUntil(clientNetwork, serverNetwork, () -> received.size() == frameCount && clientDrained.get());

        assertNull(clientError.get());
        assertNull(serverError.get());
        for (int i = 0; i < frameCount; i++) {
          assertArrayEquals(expected.get(i), received.get(i));
        }
        client.close();
      }
    }
  }

  @Test
  void deterministicRecordingAndPlaybackMatchOnTlsCleanClose(@TempDir Path tempDir) throws Exception {
    Path recordingFile = tempDir.resolve("tls-session.log");
    SSLContext serverContext = serverContext();
    SSLContext clientContext = clientContext(true);
    InetAddress loopback = loopbackAddress();
    byte[] requestPayload = "ping-tls-deterministic".getBytes(StandardCharsets.UTF_8);
    int serverPort;

    SaveDeterministic recorder = new SaveDeterministic(recordingFile);
    try (NetworkSelector serverNetwork = new NetworkSelector(new NotDeterministic(), TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(recorder, TlsConfig.from(clientContext))) {
      AtomicInteger serverClosed = new AtomicInteger();
      AtomicBoolean serverEchoSent = new AtomicBoolean();
      AtomicInteger recordedConnected = new AtomicInteger();
      AtomicInteger recordedClosed = new AtomicInteger();
      AtomicReference<IOException> recordedError = new AtomicReference<>();
      List<byte[]> recordedReceived = new ArrayList<>();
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
                          serverEchoSent.set(true);
                          channel.send(message);
                        }

                        @Override
                        public void writeBufferDrained(MessageChannel<byte[], byte[]> channel) {
                          if (serverEchoSent.get()) {
                            channel.close();
                          }
                        }

                        @Override
                        public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                          throw new AssertionError(e);
                        }

                        @Override
                        public void closed(MessageChannel<byte[], byte[]> channel) {
                          serverClosed.incrementAndGet();
                        }
                      });
                }
              })) {
        serverPort = listener.getPort();
        new FramedConnection<>(
            clientNetwork,
            new InetSocketAddress(loopback, serverPort),
            RAW_CODEC,
            RAW_CODEC,
            new MessageChannelHandler<>() {
              @Override
              public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
                recordedReceived.add(message);
              }

              @Override
              public void connected(MessageChannel<byte[], byte[]> channel) {
                recordedConnected.incrementAndGet();
                channel.send(requestPayload);
              }

              @Override
              public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
                recordedError.set(e);
              }

              @Override
              public void closed(MessageChannel<byte[], byte[]> channel) {
                recordedClosed.incrementAndGet();
              }
            });
        tickUntil(clientNetwork, serverNetwork, () -> recordedClosed.get() == 1 || recordedError.get() != null);
        assertNull(recordedError.get());
        assertEquals(1, recordedClosed.get());
        assertEquals(1, recordedConnected.get());
        assertEquals(1, recordedReceived.size());
        assertArrayEquals(requestPayload, recordedReceived.getFirst());
      }
    } finally {
      recorder.endLog();
    }

    LoadDeterministic playback = new LoadDeterministic(recordingFile, false);
    try (NetworkSelector playbackNetwork = new NetworkSelector(playback, TlsConfig.from(clientContext))) {
      AtomicInteger playbackConnected = new AtomicInteger();
      AtomicInteger playbackClosed = new AtomicInteger();
      AtomicReference<IOException> playbackError = new AtomicReference<>();
      List<byte[]> playbackReceived = new ArrayList<>();
      new FramedConnection<>(
          playbackNetwork,
          new InetSocketAddress(loopback, serverPort),
          RAW_CODEC,
          RAW_CODEC,
          new MessageChannelHandler<>() {
            @Override
            public void handle(MessageChannel<byte[], byte[]> channel, byte[] message) {
              playbackReceived.add(message);
            }

            @Override
            public void connected(MessageChannel<byte[], byte[]> channel) {
              playbackConnected.incrementAndGet();
              channel.send(requestPayload);
            }

            @Override
            public void error(MessageChannel<byte[], byte[]> channel, IOException e) {
              playbackError.set(e);
            }

            @Override
            public void closed(MessageChannel<byte[], byte[]> channel) {
              playbackClosed.incrementAndGet();
            }
          });
      tickUntil(playbackNetwork, () -> playbackClosed.get() == 1 || playbackError.get() != null);
      assertNull(playbackError.get());
      assertEquals(1, playbackClosed.get());
      assertEquals(1, playbackConnected.get());
      assertEquals(1, playbackReceived.size());
      assertArrayEquals(requestPayload, playbackReceived.getFirst());
    } finally {
      playback.endLog();
    }
  }

  private static boolean isClosed(FramedConnection<?, ?> connection) {
    try {
      Field closedField = FramedConnection.class.getDeclaredField("closed");
      closedField.setAccessible(true);
      return closedField.getBoolean(connection);
    } catch (ReflectiveOperationException e) {
      throw new LinkageError(e.getMessage(), e);
    }
  }

  private static @Nullable SelectionKey getKey(FramedConnection<?, ?> connection) {
    try {
      Field keyField = FramedConnection.class.getDeclaredField("key");
      keyField.setAccessible(true);
      return (SelectionKey) keyField.get(connection);
    } catch (ReflectiveOperationException e) {
      throw new LinkageError(e.getMessage(), e);
    }
  }

  private static SSLEngine getTlsEngine(FramedConnection<?, ?> connection) {
    try {
      Field engineField = FramedConnection.class.getDeclaredField("tlsEngine");
      engineField.setAccessible(true);
      SSLEngine engine = (SSLEngine) engineField.get(connection);
      assertNotNull(engine);
      return engine;
    } catch (ReflectiveOperationException e) {
      throw new LinkageError(e.getMessage(), e);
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
