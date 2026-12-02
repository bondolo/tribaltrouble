package com.oddlabs.tt.net;

import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.createActiveProfile;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.createGame;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.setUpMatchmakingDatabase;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.tickUntil;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.matchserver.DBInterface;
import com.oddlabs.matchserver.DBUtils;
import com.oddlabs.matchserver.MatchmakingServer;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.net.MatchmakingIntegrationSupport.RecordingProfileListener;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Exercises production matchmaking clients against a loopback server over framed TCP connections.
@Timeout(20)
final class MatchmakingIntegrationTest {
  private static final SerdeMessageCodec<Game> GAME_CODEC = new SerdeMessageCodec<>(Game.class);
  private final DBUtils dbUtils;
  private final DBInterface database;

  MatchmakingIntegrationTest() throws SQLException {
    this.dbUtils = DBUtils.createInMemoryDatabase();
    this.database = new DBInterface(dbUtils);
  }

  @BeforeEach
  void setUpDatabase() throws SQLException {
    setUpMatchmakingDatabase(dbUtils, database);
  }

  @AfterEach
  void closeDatabase() {
    dbUtils.close();
  }

  private record GameDatabaseState(
      String status, GameSpeed speed, int winner, int reportCount, int reportTick, int team1Score, int team2Score) {}

  private @Nullable GameDatabaseState readGameDatabaseState(String gameName) {
    String sql =
        "SELECT g.status, g.speed, g.winner, COUNT(r.tick) AS report_count, "
            + "COALESCE(MAX(r.tick), -1) AS report_tick, "
            + "COALESCE(MAX(r.team1), -1) AS team1_score, "
            + "COALESCE(MAX(r.team2), -1) AS team2_score "
            + "FROM games g LEFT JOIN game_reports r ON r.game_id = g.id "
            + "WHERE g.name = ? GROUP BY g.id";
    try (Connection connection = dbUtils.createDatabaseConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, gameName);
      try (ResultSet result = statement.executeQuery()) {
        if (!result.next()) {
          return null;
        }
        return new GameDatabaseState(
            result.getString("status"),
            GameSpeed.values()[result.getInt("speed")],
            result.getInt("winner"),
            result.getInt("report_count"),
            result.getInt("report_tick"),
            result.getInt("team1_score"),
            result.getInt("team2_score"));
      }
    } catch (SQLException e) {
      throw new AssertionError("Could not read the integration game's database state", e);
    }
  }

  private boolean profileHasGame(String nickname) {
    try (Connection connection = dbUtils.createDatabaseConnection();
        PreparedStatement statement =
            connection.prepareStatement("SELECT game_id FROM online_profiles WHERE nick = ?")) {
      statement.setString(1, nickname);
      try (ResultSet result = statement.executeQuery()) {
        if (!result.next()) {
          return false;
        }
        result.getInt("game_id");
        return !result.wasNull();
      }
    } catch (SQLException e) {
      throw new AssertionError("Could not read the integration profile's game state", e);
    }
  }

  private static final class RecordingMatchmakingListener implements MatchmakingListener {
    private final Set<MatchmakingListType> clearedLists = EnumSet.noneOf(MatchmakingListType.class);
    private final List<MatchmakingListType> listUpdateStarts = new ArrayList<>();
    private final List<List<Profile>> profileLists = new ArrayList<>();
    private final List<List<HostedGame>> gameLists = new ArrayList<>();
    private final List<List<ChatRoomEntry>> chatRoomLists = new ArrayList<>();
    private final List<List<RankingEntry>> rankingLists = new ArrayList<>();
    private final List<ChatRoomInfo> joinedRooms = new ArrayList<>();
    private final List<ChatRoomInfo> updatedRooms = new ArrayList<>();
    private final List<MatchmakingError> loginErrors = new ArrayList<>();
    private int loginCount;
    private int connectionLostCount;

    @Override
    public void clearList(MatchmakingListType listType) {
      clearedLists.add(listType);
      listUpdateStarts.add(listType);
    }

    @Override
    public void receivedGameList(List<HostedGame> games) {
      gameLists.add(games);
    }

    @Override
    public void receivedChatRoomList(List<ChatRoomEntry> chatRooms) {
      chatRoomLists.add(chatRooms);
    }

    @Override
    public void receivedRankingList(List<RankingEntry> rankings) {
      rankingLists.add(rankings);
    }

    @Override
    public void loggedIn() {
      loginCount++;
    }

    @Override
    public void loginError(MatchmakingError error) {
      loginErrors.add(error);
    }

    @Override
    public void receivedProfiles(List<Profile> profiles, @Nullable String last_nick) {
      profileLists.add(profiles);
    }

    @Override
    public void joinedChat(ChatRoomInfo info) {
      joinedRooms.add(info);
    }

    @Override
    public void updateChatRoom(ChatRoomInfo info) {
      updatedRooms.add(info);
    }

    @Override
    public void connectionLost() {
      connectionLostCount++;
    }
  }

  private static final class RecordingUiListener implements MatchmakingUiListener {
    private @Nullable String profileInfo;
    private @Nullable MatchmakingError error;

    @Override
    public void onProfileReceived(String profileInfo) {
      this.profileInfo = profileInfo;
    }

    @Override
    public void onErrorReceived(MatchmakingError error) {
      this.error = error;
    }
  }

  private static final class RecordingTunnelHandler implements MessageChannelHandler<Game, Game> {
    private final List<Game> messages = new ArrayList<>();
    private boolean connected;
    private @Nullable IOException error;

    @Override
    public void connected(MessageChannel<Game, Game> channel) {
      connected = true;
    }

    @Override
    public void handle(MessageChannel<Game, Game> channel, Game message) {
      messages.add(message);
    }

    @Override
    public void error(MessageChannel<Game, Game> channel, IOException e) {
      error = e;
    }
  }

  private static final class TunnelHarness implements TunnelledConnectionListener.Listener, AutoCloseable {
    private final RecordingTunnelHandler handler = new RecordingTunnelHandler();
    private final TunnelledConnectionListener listener;
    private @Nullable MessageChannel<Game, Game> channel;
    private @Nullable TunnelIdentifier identifier;

    TunnelHarness(MatchmakingClient matchmakingClient) {
      listener = new TunnelledConnectionListener(matchmakingClient, this);
    }

    @Override
    public void incomingTunnel(TunnelIdentifier identifier) {
      this.identifier = identifier;
      channel = listener.accept(GAME_CODEC, GAME_CODEC, _ -> handler);
    }

    @Override
    public void error(IOException e) {
      handler.error = e;
    }

    boolean hasTunnel() {
      return channel != null;
    }

    MessageChannel<Game, Game> getChannel() {
      return Objects.requireNonNull(channel);
    }

    TunnelIdentifier getIdentifier() {
      return Objects.requireNonNull(identifier);
    }

    @Override
    public void close() {
      listener.close();
    }
  }

  @Test
  void clientsExerciseAuthenticationProfilesListsChatAndTunnelOverTcp() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    Login returningLogin = new Login("returninguser", "returning-password");
    database.createUser(returningLogin, new LoginDetails("returning@example.com"), null);

    NetworkSelector selector = new NetworkSelector(new NotDeterministic());
    try (Network network = new Network(selector);
        MatchmakingServer server = new MatchmakingServer(selector, loopback, 0, database);
        MatchmakingClient host = new MatchmakingClient(network, new InetSocketAddress(loopback, server.getPort()));
        MatchmakingClient guest = new MatchmakingClient(network, new InetSocketAddress(loopback, server.getPort()));
        MatchmakingClient returning =
            new MatchmakingClient(network, new InetSocketAddress(loopback, server.getPort()));
        MatchmakingClient duplicate =
            new MatchmakingClient(network, new InetSocketAddress(loopback, server.getPort()))) {
      RecordingMatchmakingListener matchmakingListener = new RecordingMatchmakingListener();
      List<ChatMessage> chatMessages = new ArrayList<>();
      network.setMatchmakingListener(matchmakingListener);
      network.getChatHub().addListener(chatMessages::add);

      host.login(selector, new Login("exercisehost", "host-password"), new LoginDetails("host@example.com"));
      tickUntil(selector, host::isConnected);
      assertEquals("exercisehost", host.getUsername());
      int hostId = Objects.requireNonNull(host.getHostId());

      RecordingProfileListener profileListener = new RecordingProfileListener();
      host.setCreatingProfileListener(profileListener);
      host.createProfile("HostHero");
      tickUntil(selector, () -> profileListener.created || profileListener.error != null);
      assertTrue(profileListener.created);
      assertNull(profileListener.error);
      for (int i = 0; i < GameSession.MIN_WINS_FOR_RANKING; i++) {
        database.increaseWins("HostHero");
      }

      host.requestProfiles();
      tickUntil(selector, () -> !matchmakingListener.profileLists.isEmpty());
      assertEquals(1, matchmakingListener.profileLists.getFirst().size());
      assertEquals("HostHero", matchmakingListener.profileLists.getFirst().getFirst().nick());

      host.setProfile("HostHero");
      tickUntil(
          selector,
          () ->
              host.getProfile() != null
                  && host.getChatRoomInfo() != null
                  && !matchmakingListener.updatedRooms.isEmpty());
      assertFalse(matchmakingListener.joinedRooms.isEmpty());
      assertFalse(matchmakingListener.updatedRooms.isEmpty());
      ChatRoomUser[] hostUsers = Objects.requireNonNull(host.getChatRoomInfo()).users();
      assertEquals(1, Objects.requireNonNull(hostUsers).length);
      assertEquals("HostHero", hostUsers[0].nick());

      guest.login(selector, null, null);
      tickUntil(selector, guest::isConnected);
      assertTrue(guest.getUsername().startsWith("Guest"));
      guest.setProfile("Guest");
      tickUntil(selector, () -> guest.getProfile() != null && guest.getChatRoomInfo() != null);

      returning.login(selector, returningLogin, null);
      tickUntil(selector, returning::isConnected);
      assertEquals("returninguser", returning.getUsername());

      duplicate.login(
          selector, new Login("exercisehost", "duplicate-password"), new LoginDetails("duplicate@example.com"));
      tickUntil(selector, () -> matchmakingListener.loginErrors.contains(MatchmakingError.USERNAME_ALREADY_EXISTS));
      assertEquals(List.of(MatchmakingError.USERNAME_ALREADY_EXISTS), matchmakingListener.loginErrors);

      Game advertisedGame = createGame("End-to-end Match");
      host.registerGame(advertisedGame);
      tickUntil(
          selector, () -> chatMessages.stream().anyMatch(message -> message.message().contains("End-to-end Match")));
      host.sendMessageToRoom("room message over TCP");
      tickUntil(
          selector,
          () ->
              chatMessages.stream()
                  .anyMatch(message ->
                      message.type() == ChatMessage.Type.CHATROOM
                          && message.message().equals("room message over TCP")));

      guest.requestList(MatchmakingListType.GAME);
      guest.requestList(MatchmakingListType.CHAT_ROOM_LIST);
      guest.requestList(MatchmakingListType.RANKING_LIST);
      tickUntil(
          selector,
          () ->
              matchmakingListener.gameLists.size() == 1
                  && matchmakingListener.chatRoomLists.size() == 1
                  && matchmakingListener.rankingLists.size() == 1);
      assertTrue(
          matchmakingListener.clearedLists.containsAll(
              EnumSet.of(
                  MatchmakingListType.GAME, MatchmakingListType.CHAT_ROOM_LIST, MatchmakingListType.RANKING_LIST)));
      assertEquals("Chatroom1", matchmakingListener.chatRoomLists.getFirst().getFirst().name());
      HostedGame listedGame = matchmakingListener.gameLists.getFirst().getFirst();
      assertEquals(hostId, listedGame.hostId());
      assertEquals(advertisedGame, listedGame.game());
      assertEquals("HostHero", matchmakingListener.rankingLists.getFirst().getFirst().name());

      RecordingUiListener uiListener = new RecordingUiListener();
      guest.setUiListener(uiListener);
      guest.requestInfo("HostHero");
      tickUntil(selector, () -> uiListener.profileInfo != null);
      assertTrue(Objects.requireNonNull(uiListener.profileInfo).contains("HostHero"));
      assertNull(uiListener.error);

      try (TunnelHarness hostTunnels = new TunnelHarness(host)) {
        RecordingTunnelHandler guestTunnelHandler = new RecordingTunnelHandler();
        TunnelledConnection<Game, Game> guestTunnel =
            new TunnelledConnection<>(guest, hostId, GAME_CODEC, GAME_CODEC, guestTunnelHandler);
        tickUntil(selector, () -> hostTunnels.hasTunnel() || guestTunnelHandler.error != null);
        assertTrue(hostTunnels.hasTunnel(), "Tunnel request failed: " + guestTunnelHandler.error);
        tickUntil(selector, guestTunnel::isConnected);
        assertTrue(hostTunnels.handler.connected);
        assertTrue(guestTunnelHandler.connected);
        int guestId = Objects.requireNonNull(guest.getHostId());
        assertEquals(guestId, hostTunnels.getIdentifier().hostId());

        Game guestPayload = createGame("Guest tunnel payload");
        guestTunnel.send(guestPayload);
        tickUntil(selector, () -> hostTunnels.handler.messages.size() == 1);
        assertEquals(guestPayload, hostTunnels.handler.messages.getFirst());

        Game hostPayload = createGame("Host tunnel response");
        hostTunnels.getChannel().send(hostPayload);
        tickUntil(selector, () -> guestTunnelHandler.messages.size() == 1);
        assertEquals(hostPayload, guestTunnelHandler.messages.getFirst());

        guestTunnel.close();
        tickUntil(selector, () -> hostTunnels.handler.error != null);
        assertFalse(guestTunnel.isConnected());
        assertNotNull(hostTunnels.handler.error);
        assertEquals(3, matchmakingListener.loginCount);
        assertEquals(0, matchmakingListener.connectionLostCount);
      }
    }
  }

  @Test
  void gameLifecycleUpdatesStatusResultsRankingsAndGameDirectory() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    NetworkSelector selector = new NetworkSelector(new NotDeterministic());
    try (Network network = new Network(selector);
        MatchmakingServer matchmakingServer = new MatchmakingServer(selector, loopback, 0, database);
        MatchmakingClient winner =
            new MatchmakingClient(network, new InetSocketAddress(loopback, matchmakingServer.getPort()));
        MatchmakingClient loser =
            new MatchmakingClient(network, new InetSocketAddress(loopback, matchmakingServer.getPort()))) {
      RecordingMatchmakingListener matchmakingListener = new RecordingMatchmakingListener();
      network.setMatchmakingListener(matchmakingListener);
      createActiveProfile(selector, winner, "gamewinner", "winner-password", "winner@example.com", "GameWinner");
      createActiveProfile(selector, loser, "gameloser", "loser-password", "loser@example.com", "GameLoser");
      for (int i = 0; i < GameSession.MIN_WINS_FOR_RANKING; i++) {
        database.increaseWins("GameWinner");
        database.increaseWins("GameLoser");
      }

      Game game = createGame("Lifecycle Match");
      winner.registerGame(game);
      tickUntil(selector, () -> readGameDatabaseState("Lifecycle Match") != null);
      GameDatabaseState createdState = Objects.requireNonNull(readGameDatabaseState("Lifecycle Match"));
      assertEquals(GameSpeed.NORMAL, createdState.speed());
      loser.requestList(MatchmakingListType.GAME);
      tickUntil(selector, () -> matchmakingListener.gameLists.size() == 1);
      assertEquals(1, matchmakingListener.gameLists.getFirst().size());
      assertEquals("Lifecycle Match", matchmakingListener.gameLists.getFirst().getFirst().game().name());

      int winnerId = Objects.requireNonNull(winner.getHostId());
      int loserId = Objects.requireNonNull(loser.getHostId());
      GameSession session =
          new GameSession(
              123456,
              List.of(new Participant(winnerId, "GameWinner", 0, 0), new Participant(loserId, "GameLoser", 1, 1)),
              false);
      assertTrue(session.validate());

      winner.notifyGameStarted(session);
      loser.notifyGameStarted(session);
      tickUntil(selector, () -> profileHasGame("GameWinner") && profileHasGame("GameLoser"));

      winner.updateGameStatus(10_001, new int[] {20, 3});
      tickUntil(
          selector,
          () -> {
            GameDatabaseState state = readGameDatabaseState("Lifecycle Match");
            return state != null && state.reportCount() == 1;
          });
      GameDatabaseState reportedState = Objects.requireNonNull(readGameDatabaseState("Lifecycle Match"));
      assertEquals(10_001, reportedState.reportTick());
      assertEquals(20, reportedState.team1Score());
      assertEquals(3, reportedState.team2Score());

      winner.notifyGameWon();
      tickUntil(selector, () -> !winner.isWaitingForGameWonAck());
      loser.notifyGameLost();
      tickUntil(
          selector,
          () -> {
            GameDatabaseState state = readGameDatabaseState("Lifecycle Match");
            return state != null && state.status().equals("completed");
          });

      tickUntil(
          selector,
          () ->
              winner.getProfile() != null
                  && winner.getProfile().wins() == GameSession.MIN_WINS_FOR_RANKING + 1
                  && loser.getProfile() != null
                  && loser.getProfile().losses() == 1);
      GameDatabaseState completedState = Objects.requireNonNull(readGameDatabaseState("Lifecycle Match"));
      assertEquals("completed", completedState.status());
      assertEquals(0, completedState.winner());
      assertEquals(1, completedState.reportCount());

      loser.requestList(MatchmakingListType.RANKING_LIST);
      tickUntil(selector, () -> matchmakingListener.rankingLists.size() == 1);
      assertEquals("GameWinner", matchmakingListener.rankingLists.getFirst().getFirst().name());

      winner.unregisterGame();
      winner.requestList(MatchmakingListType.GAME);
      tickUntil(
          selector,
          () ->
              matchmakingListener.listUpdateStarts.stream()
                      .filter(listType -> listType == MatchmakingListType.GAME)
                      .count()
                  == 2);
      winner.requestList(MatchmakingListType.RANKING_LIST);
      tickUntil(selector, () -> matchmakingListener.rankingLists.size() == 2);
      assertEquals(1, matchmakingListener.gameLists.size());
    }
  }
}
