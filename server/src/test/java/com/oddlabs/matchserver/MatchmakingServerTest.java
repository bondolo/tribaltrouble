package com.oddlabs.matchserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.wire.MatchmakingRequest;
import com.oddlabs.matchmaking.wire.MatchmakingResponse;
import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.net.TlsConfig;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// End-to-end loopback tests for [MatchmakingServer] authentication, profiles, chat, game listing, and tunnel relay.
@NullMarked
@Timeout(15)
final class MatchmakingServerTest {
  private static final long IO_TIMEOUT_NANOS = 5_000_000_000L;
  private static final int REVISION = 1116;
  private static final int INITIAL_SERVER_COUNTER = 1;

  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<SerdePayload> PAYLOAD_CODEC = new SerdeMessageCodec<>(SerdePayload.class);
  private static final SerdeMessageCodec<Game> GAME_CODEC = new SerdeMessageCodec<>(Game.class);
  private final DBUtils dbUtils;
  private final DBInterface database;

  MatchmakingServerTest() throws SQLException {
    this.dbUtils = DBUtils.createInMemoryDatabase();
    this.database = new DBInterface(dbUtils);
  }

  @BeforeEach
  void setUpDatabase() throws SQLException {
    database.initDropGames();
    database.clearOnlineProfiles();
  }

  @AfterEach
  void closeDatabase() {
    dbUtils.close();
  }

  private static void tickUntil(NetworkSelector network, BooleanSupplier condition)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + IO_TIMEOUT_NANOS;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for matchmaking server condition");
  }

  private static SerdePayload serdePayload(String json) throws IOException {
    return PAYLOAD_CODEC.decode(ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8)));
  }

  private static final class RecordingClient implements AutoCloseable {
    final List<MatchmakingResponse> responses = new ArrayList<>();
    final AtomicReference<IOException> error = new AtomicReference<>();
    final FramedConnection<MatchmakingRequest, MatchmakingResponse> channel;

    RecordingClient(NetworkSelector network, int port) {
      this(network, InetAddress.getLoopbackAddress(), port);
    }

    RecordingClient(NetworkSelector network, InetAddress address, int port) {
      this.channel =
          new FramedConnection<>(
              network,
              new InetSocketAddress(address, port),
              REQUEST_CODEC,
              RESPONSE_CODEC,
              new MessageChannelHandler<>() {
                @Override
                public void handle(
                    MessageChannel<MatchmakingRequest, MatchmakingResponse> ch, MatchmakingResponse message) {
                  responses.add(message);
                }

                @Override
                public void error(MessageChannel<MatchmakingRequest, MatchmakingResponse> ch, IOException e) {
                  error.set(e);
                }
              });
    }

    <T extends MatchmakingResponse> T findFirst(Class<T> type) {
      return responses.stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    boolean has(Class<?> type) {
      return responses.stream().anyMatch(type::isInstance);
    }

    @Override
    public void close() {
      channel.close();
    }
  }

  @Test
  void rejectsUnsupportedProtocolVersion() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient client = new RecordingClient(network, server.getPort())) {
      client.channel.send(new MatchmakingRequest.LoginRequest(99, new Login("bad", "pw"), REVISION));

      tickUntil(network, () -> client.has(MatchmakingResponse.UnsupportedProtocolVersion.class));

      MatchmakingResponse.UnsupportedProtocolVersion unsupported =
          client.findFirst(MatchmakingResponse.UnsupportedProtocolVersion.class);
      assertEquals(MatchmakingRequest.PROTOCOL_VERSION, unsupported.expectedVersion());
      assertEquals(99, unsupported.actualVersion());
    }
  }

  @Test
  void countersAreIsolatedBetweenServers() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer firstServer = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        MatchmakingServer secondServer = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient firstClient = new RecordingClient(network, firstServer.getPort());
        RecordingClient secondClient = new RecordingClient(network, secondServer.getPort());
        RecordingClient nextFirstServerClient = new RecordingClient(network, firstServer.getPort())) {
      firstClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      secondClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(
          network,
          () ->
              firstClient.has(MatchmakingResponse.LoginOk.class)
                  && secondClient.has(MatchmakingResponse.LoginOk.class));

      nextFirstServerClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> nextFirstServerClient.has(MatchmakingResponse.LoginOk.class));

      assertEquals(
          "Guest" + INITIAL_SERVER_COUNTER, firstClient.findFirst(MatchmakingResponse.LoginOk.class).username());
      assertEquals(
          "Guest" + INITIAL_SERVER_COUNTER, secondClient.findFirst(MatchmakingResponse.LoginOk.class).username());
      assertEquals(
          "Guest" + (INITIAL_SERVER_COUNTER + 1),
          nextFirstServerClient.findFirst(MatchmakingResponse.LoginOk.class).username());

      firstClient.channel.send(new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0));
      secondClient.channel.send(new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0));
      nextFirstServerClient.channel.send(new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0));
      tickUntil(
          network,
          () ->
              firstClient.has(MatchmakingResponse.UpdateComplete.class)
                  && secondClient.has(MatchmakingResponse.UpdateComplete.class)
                  && nextFirstServerClient.has(MatchmakingResponse.UpdateComplete.class));

      int initialRandomKey = new Random(INITIAL_SERVER_COUNTER).nextInt();
      int nextRandomKey = new Random(INITIAL_SERVER_COUNTER + 1).nextInt();
      assertEquals(initialRandomKey, firstClient.findFirst(MatchmakingResponse.UpdateComplete.class).nextUpdateKey());
      assertEquals(initialRandomKey, secondClient.findFirst(MatchmakingResponse.UpdateComplete.class).nextUpdateKey());
      assertEquals(
          nextRandomKey, nextFirstServerClient.findFirst(MatchmakingResponse.UpdateComplete.class).nextUpdateKey());
    }
  }

  @Test
  void databaseFailureClosesAndDeregistersClient() throws Exception {
    try (Connection connection = dbUtils.createDatabaseConnection();
        Statement statement = connection.createStatement()) {
      statement.executeUpdate("DROP TABLE online_profiles");
    }

    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient client = new RecordingClient(network, server.getPort())) {
      client.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> client.has(MatchmakingResponse.LoginOk.class));
      int hostId = client.findFirst(MatchmakingResponse.LoginOk.class).hostId();

      client.channel.send(new MatchmakingRequest.SetProfile("Guest1"));
      tickUntil(network, () -> client.error.get() != null);

      assertNull(server.getClientFromID(hostId));
      assertNull(server.getActiveClient("Guest1"));
    }
  }

  @Test
  void createUserProfileChatGameListingAndTunnelRelay() throws Exception {
    Game hostedGame =
        new Game(
            "Matchmaking Test Game",
            MapSize.MEDIUM,
            Terrain.NATIVE,
            (byte) 5,
            (byte) 5,
            (byte) 5,
            false,
            GameSpeed.NORMAL,
            "MM-CODE",
            0.5f,
            250);
    SerdePayload tunnelPayload = serdePayload("{\"type\":\"Chat\",\"text\":\"hello over tunnel\"}");

    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient hostClient = new RecordingClient(network, server.getPort());
        RecordingClient guestClient = new RecordingClient(network, server.getPort())) {

      hostClient.channel.send(
          new MatchmakingRequest.CreateUser(
              new Login("mmuser1", "passhash1"), new LoginDetails("mm1@example.com"), REVISION));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.LoginOk.class) || hostClient.error.get() != null);
      assertNull(hostClient.error.get());
      MatchmakingResponse.LoginOk hostLoginOk = hostClient.findFirst(MatchmakingResponse.LoginOk.class);
      assertEquals("mmuser1", hostLoginOk.username());
      int hostId = hostLoginOk.hostId();

      hostClient.channel.send(new MatchmakingRequest.CreateProfile("HeroOne"));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.CreateProfileSuccess.class));

      hostClient.channel.send(new MatchmakingRequest.RequestProfiles());
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.UpdateProfileList.class));
      MatchmakingResponse.UpdateProfileList profileList =
          hostClient.findFirst(MatchmakingResponse.UpdateProfileList.class);
      assertEquals(1, profileList.profiles().size());
      assertEquals("HeroOne", profileList.profiles().getFirst().nick());

      hostClient.channel.send(new MatchmakingRequest.SetProfile("HeroOne"));
      tickUntil(
          network,
          () ->
              hostClient.has(MatchmakingResponse.UpdateProfile.class)
                  && hostClient.has(MatchmakingResponse.JoiningChatRoom.class)
                  && hostClient.has(MatchmakingResponse.ChatRoomUsers.class));

      hostClient.channel.send(new MatchmakingRequest.RegisterGame(GAME_CODEC.encodePayload(hostedGame)));
      tickUntil(
          network,
          () ->
              hostClient.responses.stream()
                  .filter(MatchmakingResponse.ChatRoomMessage.class::isInstance)
                  .map(MatchmakingResponse.ChatRoomMessage.class::cast)
                  .anyMatch(msg -> msg.message().contains("Matchmaking Test Game")));

      guestClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.LoginOk.class) || guestClient.error.get() != null);
      assertNull(guestClient.error.get());

      guestClient.channel.send(new MatchmakingRequest.SetProfile("Guest"));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.JoiningChatRoom.class));

      guestClient.channel.send(new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.UpdateComplete.class));

      assertEquals(MatchmakingListType.GAME, guestClient.findFirst(MatchmakingResponse.UpdateStart.class).listType());
      MatchmakingResponse.UpdateGameList gameList = guestClient.findFirst(MatchmakingResponse.UpdateGameList.class);
      assertEquals(1, gameList.games().size());
      GameHost listed = gameList.games().getFirst();
      assertEquals(hostId, listed.hostId());
      assertEquals(hostedGame, GAME_CODEC.decodePayload(listed.game()));

      guestClient.channel.send(new MatchmakingRequest.OpenTunnel(hostId, 1));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.TunnelOpened.class));
      var opened = hostClient.findFirst(MatchmakingResponse.TunnelOpened.class);
      HostSequenceID tunnelId = opened.from();
      assertEquals(guestClient.findFirst(MatchmakingResponse.LoginOk.class).hostId(), tunnelId.hostId());

      hostClient.channel.send(new MatchmakingRequest.AcceptTunnel(tunnelId));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.TunnelAccepted.class));
      assertEquals(tunnelId, guestClient.findFirst(MatchmakingResponse.TunnelAccepted.class).from());

      guestClient.channel.send(new MatchmakingRequest.RouteTunnelPayload(tunnelId, tunnelPayload));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.ReceiveTunnelPayload.class));
      var received =
          assertInstanceOf(
              MatchmakingResponse.ReceiveTunnelPayload.class,
              hostClient.findFirst(MatchmakingResponse.ReceiveTunnelPayload.class));
      assertEquals(tunnelId, received.from());
      assertEquals(tunnelPayload, received.payload());

      guestClient.channel.send(new MatchmakingRequest.CloseTunnel(tunnelId));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.TunnelClosed.class));
      assertEquals(tunnelId, hostClient.findFirst(MatchmakingResponse.TunnelClosed.class).from());

      assertNull(hostClient.error.get());
      assertNull(guestClient.error.get());
    }
  }

  @Test
  void rejectsPreAuthAndDuplicateAuthRequests() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient preAuthClient = new RecordingClient(network, server.getPort());
        RecordingClient duplicateAuthClient = new RecordingClient(network, server.getPort())) {
      preAuthClient.channel.send(new MatchmakingRequest.RequestProfiles());
      tickUntil(network, () -> preAuthClient.error.get() != null);
      assertTrue(preAuthClient.responses.isEmpty());

      duplicateAuthClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> duplicateAuthClient.has(MatchmakingResponse.LoginOk.class));
      duplicateAuthClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> duplicateAuthClient.error.get() != null);
    }
  }

  @Test
  void preAuthPerIpLimitRejectsSocketsAndReleasesCapacityOnDisconnect() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database, 2, 1);
        RecordingClient firstClient = new RecordingClient(network, server.getPort())) {
      tickUntil(network, () -> server.preAuthSessionCount() == 1);

      try (RecordingClient rejectedClient = new RecordingClient(network, server.getPort())) {
        tickUntil(network, () -> rejectedClient.error.get() != null);
      }

      assertEquals(1, server.preAuthSessionCount());

      firstClient.close();
      tickUntil(network, () -> server.preAuthSessionCount() == 0);

      try (RecordingClient replacementClient = new RecordingClient(network, server.getPort())) {
        tickUntil(network, () -> server.preAuthSessionCount() == 1);
        assertNull(replacementClient.error.get());
      }
    }
  }

  @Test
  void preAuthGlobalLimitRejectsSocketsAndReleasesCapacityOnDisconnect() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database, 1, 2);
        RecordingClient firstClient = new RecordingClient(network, server.getPort())) {
      tickUntil(network, () -> server.preAuthSessionCount() == 1);

      try (RecordingClient rejectedClient = new RecordingClient(network, server.getPort())) {
        tickUntil(network, () -> rejectedClient.error.get() != null);
      }

      assertEquals(1, server.preAuthSessionCount());

      firstClient.close();
      tickUntil(network, () -> server.preAuthSessionCount() == 0);

      try (RecordingClient replacementClient = new RecordingClient(network, server.getPort())) {
        tickUntil(network, () -> server.preAuthSessionCount() == 1);
        assertNull(replacementClient.error.get());
      }
    }
  }

  @Test
  void failedLoginCanRetryOnSameConnection() throws Exception {
    database.createUser(new Login("retryuser", "secretpass"), new LoginDetails("retry@example.com"), null);

    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient client = new RecordingClient(network, server.getPort())) {
      client.channel.send(
          new MatchmakingRequest.LoginRequest(
              MatchmakingRequest.PROTOCOL_VERSION, new Login("retryuser", "wrongpass"), REVISION));
      tickUntil(network, () -> client.has(MatchmakingResponse.LoginError.class));
      MatchmakingResponse.LoginError loginError = client.findFirst(MatchmakingResponse.LoginError.class);
      assertEquals(MatchmakingError.USER_NO_SUCH_USER, loginError.error());
      assertEquals(1, server.preAuthSessionCount());

      client.channel.send(
          new MatchmakingRequest.LoginRequest(
              MatchmakingRequest.PROTOCOL_VERSION, new Login("retryuser", "secretpass"), REVISION));
      tickUntil(network, () -> client.has(MatchmakingResponse.LoginOk.class));

      assertEquals("retryuser", client.findFirst(MatchmakingResponse.LoginOk.class).username());
      assertEquals(0, server.preAuthSessionCount());
      assertNull(client.error.get());
    }
  }

  @Test
  void rejectsMalformedRegisterGamePayloadWithoutListingGame() throws Exception {
    try (NetworkSelector network = new NetworkSelector();
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0, database);
        RecordingClient hostClient = new RecordingClient(network, server.getPort());
        RecordingClient guestClient = new RecordingClient(network, server.getPort())) {
      hostClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.LoginOk.class));
      hostClient.channel.send(new MatchmakingRequest.SetProfile("MalformedHost"));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.JoiningChatRoom.class));

      hostClient.channel.send(new MatchmakingRequest.RegisterGame(serdePayload("{}")));

      guestClient.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.LoginOk.class));
      guestClient.channel.send(new MatchmakingRequest.SetProfile("ListingChecker"));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.JoiningChatRoom.class));

      guestClient.channel.send(new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0));
      tickUntil(network, () -> guestClient.has(MatchmakingResponse.UpdateComplete.class));
      assertTrue(!guestClient.has(MatchmakingResponse.UpdateGameList.class));
      assertNull(hostClient.error.get());
      assertNull(guestClient.error.get());
    }
  }

  @Test
  void runServerFailsFastWithoutServerTlsIdentity() throws Exception {
    SSLContext clientOnly = SSLContext.getInstance("TLS");
    clientOnly.init(null, null, new SecureRandom());

    assertThrows(
        IOException.class, () -> MatchmakingServer.runServer("jdbc:sqlite::memory:", TlsConfig.from(clientOnly)));
  }

  @Test
  void loginOverTlsLoopbackSucceeds() throws Exception {
    char[] password = "tribal-trouble-test".toCharArray();
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    try (InputStream input =
        MatchmakingServerTest.class.getResourceAsStream("/com/oddlabs/matchserver/tls-test-keystore.p12")) {
      assertNotNull(input);
      keyStore.load(input, password);
    }
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(keyStore, password);
    SSLContext serverContext = SSLContext.getInstance("TLS");
    serverContext.init(kmf.getKeyManagers(), null, new SecureRandom());

    KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
    trustStore.load(null, password);
    trustStore.setCertificateEntry("test-server", keyStore.getCertificate("tls-test"));
    TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(trustStore);
    SSLContext clientContext = SSLContext.getInstance("TLS");
    clientContext.init(null, tmf.getTrustManagers(), new SecureRandom());

    InetAddress loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
    try (NetworkSelector serverNetwork = new NetworkSelector(TlsConfig.from(serverContext));
        NetworkSelector clientNetwork = new NetworkSelector(TlsConfig.from(clientContext));
        MatchmakingServer server = new MatchmakingServer(serverNetwork, loopback, 0, database);
        RecordingClient client = new RecordingClient(clientNetwork, loopback, server.getPort())) {
      client.channel.send(new MatchmakingRequest.LoginAsGuest(REVISION));
      long deadline = System.nanoTime() + IO_TIMEOUT_NANOS;
      while (!client.has(MatchmakingResponse.LoginOk.class)
          && client.error.get() == null
          && System.nanoTime() < deadline) {
        serverNetwork.tick();
        clientNetwork.tick();
        Thread.sleep(1);
      }

      assertNull(client.error.get());
      assertTrue(client.has(MatchmakingResponse.LoginOk.class));
    }
  }

  @Test
  void runServerRejectsInvalidPreAuthLimitSystemProperties() throws Exception {
    SSLContext clientOnly = SSLContext.getInstance("TLS");
    clientOnly.init(null, null, new SecureRandom());
    TlsConfig tlsConfig = TlsConfig.from(clientOnly);

    String[] propertyNames = {
      "tribaltrouble.matchserver.maxPreAuthSessions", "tribaltrouble.matchserver.maxPreAuthPerIp"
    };
    String[] invalidValues = {"0", "not-a-number"};
    for (String propertyName : propertyNames) {
      for (String invalidValue : invalidValues) {
        String previous = System.getProperty(propertyName);
        System.setProperty(propertyName, invalidValue);
        try {
          assertThrows(
              IllegalArgumentException.class, () -> MatchmakingServer.runServer("jdbc:sqlite::memory:", tlsConfig));
        } finally {
          if (previous == null) {
            System.clearProperty(propertyName);
          } else {
            System.setProperty(propertyName, previous);
          }
        }
      }
    }
  }
}
