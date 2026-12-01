package com.oddlabs.matchserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// End-to-end loopback tests for [MatchmakingServer] authentication, profiles, chat, game listing, and tunnel relay.
@NullMarked
@Timeout(15)
final class MatchmakingServerTest {
  private static final long IO_TIMEOUT_NANOS = 5_000_000_000L;
  private static final int REVISION = 1116;

  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<SerdePayload> PAYLOAD_CODEC = new SerdeMessageCodec<>(SerdePayload.class);
  private static final SerdeMessageCodec<Game> GAME_CODEC = new SerdeMessageCodec<>(Game.class);

  @BeforeAll
  static void setUpDatabase() {
    DBUtils.initInMemoryDatabase();
    DBInterface.initDropGames();
    DBInterface.clearOnlineProfiles();
  }

  private static void tickUntil(NetworkSelector network, BooleanSupplier condition) throws InterruptedException {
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
      this.channel =
          new FramedConnection<>(
              network,
              new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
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
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic());
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0);
        RecordingClient client = new RecordingClient(network, server.getPort())) {
      client.channel.send(new MatchmakingRequest.LoginRequest(99, new Login("bad", "pw"), "127.0.0.1", REVISION));

      tickUntil(network, () -> client.has(MatchmakingResponse.UnsupportedProtocolVersion.class));

      MatchmakingResponse.UnsupportedProtocolVersion unsupported =
          client.findFirst(MatchmakingResponse.UnsupportedProtocolVersion.class);
      assertEquals(MatchmakingRequest.PROTOCOL_VERSION, unsupported.expectedVersion());
      assertEquals(99, unsupported.actualVersion());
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

    try (NetworkSelector network = new NetworkSelector(new NotDeterministic());
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0);
        RecordingClient hostClient = new RecordingClient(network, server.getPort());
        RecordingClient guestClient = new RecordingClient(network, server.getPort())) {

      hostClient.channel.send(
          new MatchmakingRequest.CreateUser(
              new Login("mmuser1", "passhash1"), new LoginDetails("mm1@example.com"), "127.0.0.1", REVISION));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.LoginOk.class) || hostClient.error.get() != null);
      assertNull(hostClient.error.get());
      MatchmakingResponse.LoginOk hostLoginOk = hostClient.findFirst(MatchmakingResponse.LoginOk.class);
      assertEquals("mmuser1", hostLoginOk.username());
      int hostId = hostLoginOk.address().hostId();

      hostClient.channel.send(new MatchmakingRequest.CreateProfile("HeroOne"));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.CreateProfileSuccess.class));

      hostClient.channel.send(new MatchmakingRequest.RequestProfiles());
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.UpdateProfileList.class));
      MatchmakingResponse.UpdateProfileList profileList =
          hostClient.findFirst(MatchmakingResponse.UpdateProfileList.class);
      assertEquals(1, profileList.profiles().size());
      assertEquals("HeroOne", profileList.profiles().getFirst().getNick());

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

      guestClient.channel.send(new MatchmakingRequest.LoginAsGuest("127.0.0.1", REVISION));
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
      assertEquals(guestClient.findFirst(MatchmakingResponse.LoginOk.class).address().hostId(), tunnelId.getHostID());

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
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic());
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0);
        RecordingClient preAuthClient = new RecordingClient(network, server.getPort());
        RecordingClient duplicateAuthClient = new RecordingClient(network, server.getPort())) {
      preAuthClient.channel.send(new MatchmakingRequest.RequestProfiles());
      tickUntil(network, () -> preAuthClient.error.get() != null);
      assertTrue(preAuthClient.responses.isEmpty());

      duplicateAuthClient.channel.send(new MatchmakingRequest.LoginAsGuest("127.0.0.1", REVISION));
      tickUntil(network, () -> duplicateAuthClient.has(MatchmakingResponse.LoginOk.class));
      duplicateAuthClient.channel.send(new MatchmakingRequest.LoginAsGuest("127.0.0.1", REVISION));
      tickUntil(network, () -> duplicateAuthClient.error.get() != null);
    }
  }

  @Test
  void rejectsMalformedRegisterGamePayloadWithoutListingGame() throws Exception {
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic());
        MatchmakingServer server = new MatchmakingServer(network, InetAddress.getLoopbackAddress(), 0);
        RecordingClient hostClient = new RecordingClient(network, server.getPort());
        RecordingClient guestClient = new RecordingClient(network, server.getPort())) {
      hostClient.channel.send(new MatchmakingRequest.LoginAsGuest("127.0.0.1", REVISION));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.LoginOk.class));
      hostClient.channel.send(new MatchmakingRequest.SetProfile("MalformedHost"));
      tickUntil(network, () -> hostClient.has(MatchmakingResponse.JoiningChatRoom.class));

      hostClient.channel.send(new MatchmakingRequest.RegisterGame(serdePayload("{}")));

      guestClient.channel.send(new MatchmakingRequest.LoginAsGuest("127.0.0.1", REVISION));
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
}
