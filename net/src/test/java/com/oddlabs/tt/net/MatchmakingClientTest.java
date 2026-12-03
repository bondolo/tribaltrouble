package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Verifies [MatchmakingClient] match lifecycle notifications and acknowledgement state transitions.
final class MatchmakingClientTest {
  private static final class RecordingChannel implements MessageChannel<MatchmakingRequest, MatchmakingResponse> {
    private final List<MatchmakingRequest> requests = new ArrayList<>();
    private boolean connected = true;

    @Override
    public void send(MatchmakingRequest request) {
      requests.add(request);
    }

    @Override
    public void send(EncodedMessage<MatchmakingRequest> encoded) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean isConnected() {
      return connected;
    }

    @Override
    public void close() {
      connected = false;
    }
  }

  @Test
  void notifyGameWonWhenDisconnectedIsNoOp() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network);
      assertFalse(client.isWaitingForGameWonAck());

      client.notifyGameWon();
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void notifyGameWonAndAckLifecycle() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      RecordingChannel channel = new RecordingChannel();
      MatchmakingClient client = new MatchmakingClient(network, channel);
      assertTrue(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());

      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());
      assertEquals(List.of(new MatchmakingRequest.GameWon()), channel.requests);

      client.handle(channel, new MatchmakingResponse.GameWonAck());
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void notifyGameStartedClearsStaleWaitingForGameWonAck() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      RecordingChannel channel = new RecordingChannel();
      MatchmakingClient client = new MatchmakingClient(network, channel);
      GameSession gameSession = new GameSession(1, List.of(), true);
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.notifyGameStarted(gameSession);
      assertFalse(client.isWaitingForGameWonAck());
      assertEquals(
          List.of(new MatchmakingRequest.GameWon(), new MatchmakingRequest.GameStarted(gameSession)), channel.requests);
    }
  }

  @Test
  void closeClearsWaitingForGameWonAck() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, new RecordingChannel());
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.close();
      assertFalse(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void matchNotificationsWhenDisconnectedAreNoOps() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network);

      client.notifyFreeQuitStop();
      client.updateGameStatus(100, new int[] {1, 0});
      client.notifyGameQuit("PlayerA");
      client.notifyGameLost();
      client.notifyGameStarted(new GameSession(1, List.of(), false));

      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void matchNotificationsForwardArgumentsWhenConnected() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      RecordingChannel channel = new RecordingChannel();
      MatchmakingClient client = new MatchmakingClient(network, channel);
      int[] status = {3, 1};

      client.notifyFreeQuitStop();
      client.updateGameStatus(200, status);
      client.notifyGameQuit("Viking1");
      client.notifyGameLost();

      assertEquals(
          List.of(
              new MatchmakingRequest.FreeQuitStop(),
              new MatchmakingRequest.UpdateGameStatus(200, List.of(3, 1)),
              new MatchmakingRequest.GameQuit("Viking1"),
              new MatchmakingRequest.GameLost()),
          channel.requests);
    }
  }

  @Test
  void updateGameListSkipsMalformedGamePayloads() throws IOException {
    var gameCodec = new SerdeMessageCodec<>(Game.class);
    var payloadCodec = new SerdeMessageCodec<>(SerdePayload.class);
    Game validGame =
        new Game(
            "Valid Hosted",
            MapSize.MEDIUM,
            Terrain.NATIVE,
            (byte) 5,
            (byte) 5,
            (byte) 5,
            false,
            GameSpeed.NORMAL,
            "CODE",
            0.5f,
            250);
    SerdePayload malformedPayload = payloadCodec.decode(ByteBuffer.wrap("{}".getBytes(StandardCharsets.UTF_8)));

    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      List<List<HostedGame>> receivedLists = new ArrayList<>();
      network.setMatchmakingListener(
          new MatchmakingListener() {
            @Override
            public void clearList(MatchmakingListType listType) {}

            @Override
            public void receivedGameList(List<HostedGame> games) {
              receivedLists.add(games);
            }

            @Override
            public void receivedChatRoomList(List<ChatRoomEntry> chatRooms) {}

            @Override
            public void receivedRankingList(List<RankingEntry> rankings) {}

            @Override
            public void loggedIn() {}

            @Override
            public void loginError(MatchmakingError error) {}

            @Override
            public void receivedProfiles(List<Profile> profiles, @Nullable String last_nick) {}

            @Override
            public void joinedChat(ChatRoomInfo info) {}

            @Override
            public void updateChatRoom(ChatRoomInfo info) {}

            @Override
            public void connectionLost() {}
          });

      RecordingChannel channel = new RecordingChannel();
      MatchmakingClient client = new MatchmakingClient(network, channel);
      client.handle(
          channel,
          new MatchmakingResponse.UpdateGameList(
              List.of(new GameHost(malformedPayload, 10, 1), new GameHost(gameCodec.encodePayload(validGame), 11, 2))));

      assertEquals(1, receivedLists.size());
      assertEquals(List.of(new HostedGame(validGame, 11, 2)), receivedLists.getFirst());
    }
  }

  @Test
  void staleChannelCloseAndErrorAreIgnored() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      List<String> events = new ArrayList<>();
      network.setMatchmakingListener(
          new MatchmakingListener() {
            @Override
            public void clearList(MatchmakingListType listType) {}

            @Override
            public void receivedGameList(List<HostedGame> games) {}

            @Override
            public void receivedChatRoomList(List<ChatRoomEntry> chatRooms) {}

            @Override
            public void receivedRankingList(List<RankingEntry> rankings) {}

            @Override
            public void loggedIn() {}

            @Override
            public void loginError(MatchmakingError error) {}

            @Override
            public void receivedProfiles(List<Profile> profiles, @Nullable String last_nick) {}

            @Override
            public void joinedChat(ChatRoomInfo info) {}

            @Override
            public void updateChatRoom(ChatRoomInfo info) {}

            @Override
            public void connectionLost() {
              events.add("connectionLost");
            }
          });

      RecordingChannel activeChannel = new RecordingChannel();
      RecordingChannel staleChannel = new RecordingChannel();
      MatchmakingClient client = new MatchmakingClient(network, activeChannel);

      client.closed(staleChannel);
      client.error(staleChannel, new IOException("stale channel failed"));
      assertTrue(client.isConnected());
      assertTrue(events.isEmpty());

      client.close();
      client.closed(activeChannel);
      client.error(activeChannel, new IOException("closed channel failed"));
      assertFalse(client.isConnected());
      assertTrue(events.isEmpty());
    }
  }
}
