package com.oddlabs.tt.net;

import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.createActiveProfile;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.createGame;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.setUpMatchmakingDatabase;
import static com.oddlabs.tt.net.MatchmakingIntegrationSupport.tickUntil;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.oddlabs.matchserver.DBInterface;
import com.oddlabs.matchserver.DBUtils;
import com.oddlabs.matchserver.MatchmakingServer;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import com.oddlabs.util.Utils;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Exercises pre-game lobby synchronization, chat, and disconnect handling over matchmaking tunnels.
@NullMarked
@Timeout(20)
final class TunnelledLobbyIntegrationTest {
  private static final int INITIAL_UNIT_COUNT = TestWorlds.loadSimulationData().rules().player().initialUnitCount();
  private static final String[] AI_NAMES = {"Bot0", "Bot1", "Bot2", "Bot3", "Bot4", "Bot5"};
  private final DBUtils dbUtils;
  private final DBInterface database;

  TunnelledLobbyIntegrationTest() throws SQLException {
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

  /// Records configuration and player updates received by a production lobby client.
  private static final class RecordingConfigurationListener implements ConfigurationListener {
    private @Nullable Game game;
    private @Nullable IslandConfig islandConfig;
    private int playerSlot = -1;
    private List<PlayerSlot> players = List.of();
    private boolean connectionLost;
    private boolean gameStarted;

    @Override
    public void connected(Client client, Game game, IslandConfig islandConfig, int playerSlot) {
      this.game = game;
      this.islandConfig = islandConfig;
      this.playerSlot = playerSlot;
    }

    @Override
    public void setPlayers(List<PlayerSlot> players) {
      this.players = players;
    }

    @Override
    public void gameStarted(LoadCallback<?, ?> loadCallback) {
      gameStarted = true;
    }

    @Override
    public void connectionLost() {
      connectionLost = true;
    }
  }

  @Test
  void lobbySessionTransfersConfigurationChatAndDisconnectOverMatchmakingTunnel() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    NetworkSelector selector = new NetworkSelector();
    try (Network network = new Network(selector);
        MatchmakingServer matchmakingServer = new MatchmakingServer(selector, loopback, 0, database);
        MatchmakingClient host =
            new MatchmakingClient(network, new InetSocketAddress(loopback, matchmakingServer.getPort()));
        MatchmakingClient guest =
            new MatchmakingClient(network, new InetSocketAddress(loopback, matchmakingServer.getPort()))) {
      List<ChatMessage> lobbyMessages = new ArrayList<>();
      network.getChatHub().addListener(lobbyMessages::add);
      createActiveProfile(selector, host, "lobbyhost", "host-password", "lobbyhost@example.com", "LobbyHost");
      createActiveProfile(selector, guest, "lobbyguest", "guest-password", "lobbyguest@example.com", "LobbyGuest");

      Game game = createGame("Tunnel Lobby");
      IslandConfig expectedConfig = new IslandConfig(Terrain.NATIVE, 256, 0.5f, 0.75f, 0.25f, 42);
      Server lobbyServer =
          new Server(selector, host, game, Utils.getLoopbackAddress(), 0, expectedConfig, true, AI_NAMES, 1234L);
      Client hostClient =
          new Client(
              lobbyServer::close,
              selector,
              host,
              network.getChatHub(),
              Client.LobbyConfig.local(lobbyServer.getPort(), INITIAL_UNIT_COUNT),
              null);
      Client guestClient =
          new Client(
              null,
              selector,
              guest,
              network.getChatHub(),
              Client.LobbyConfig.tunnelled(Objects.requireNonNull(host.getHostId()), INITIAL_UNIT_COUNT),
              null);
      RecordingConfigurationListener hostConfiguration = new RecordingConfigurationListener();
      RecordingConfigurationListener guestConfiguration = new RecordingConfigurationListener();
      hostClient.setConfigurationListener(hostConfiguration);
      guestClient.setConfigurationListener(guestConfiguration);

      try {
        tickUntil(
            selector,
            () ->
                hostConfiguration.islandConfig != null
                    && guestConfiguration.islandConfig != null
                    && hostConfiguration.players.size() >= 2
                    && guestConfiguration.players.size() >= 2);

        assertEquals(game, hostConfiguration.game);
        assertEquals(game, guestConfiguration.game);
        assertEquals(expectedConfig, hostConfiguration.islandConfig);
        assertEquals(expectedConfig, guestConfiguration.islandConfig);
        assertEquals(0, hostConfiguration.playerSlot);
        assertEquals(1, guestConfiguration.playerSlot);
        assertFalse(hostConfiguration.gameStarted);
        assertEquals(SlotType.HUMAN, hostConfiguration.players.getFirst().getType());
        assertEquals("LobbyHost", Objects.requireNonNull(hostConfiguration.players.getFirst().getInfo()).name());
        assertEquals(Objects.requireNonNull(host.getHostId()), hostConfiguration.players.getFirst().getHostId());
        assertEquals(1000, hostConfiguration.players.getFirst().getRating());
        assertEquals(SlotType.HUMAN, guestConfiguration.players.get(1).getType());
        assertEquals("LobbyGuest", Objects.requireNonNull(guestConfiguration.players.get(1).getInfo()).name());
        assertEquals(Objects.requireNonNull(guest.getHostId()), guestConfiguration.players.get(1).getHostId());
        assertEquals(1000, guestConfiguration.players.get(1).getRating());

        guestClient.chat("guest lobby chat over matchmaking tunnel");
        tickUntil(
            selector,
            () ->
                lobbyMessages.stream()
                    .anyMatch(message -> message.message().equals("guest lobby chat over matchmaking tunnel")));

        guestClient.close();
        tickUntil(
            selector,
            () -> hostConfiguration.players.size() >= 2 && hostConfiguration.players.get(1).getType() == SlotType.OPEN);
        assertNull(hostConfiguration.players.get(1).getInfo());
        assertFalse(hostConfiguration.connectionLost);
      } finally {
        guestClient.close();
        hostClient.close();
        lobbyServer.close();
      }
    }
  }
}
