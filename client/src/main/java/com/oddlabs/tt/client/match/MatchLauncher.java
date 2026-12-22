package com.oddlabs.tt.client.match;

import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.client.Peer;
import com.oddlabs.tt.client.resource.AudioRegistry;
import com.oddlabs.tt.client.screen.ScreenManager;
import com.oddlabs.tt.client.trigger.GameOverTrigger;
import com.oddlabs.tt.client.viewer.InGameInfo;
import com.oddlabs.tt.client.viewer.MultiplayerGameInfo;
import com.oddlabs.tt.client.viewer.WorldInitAction;
import com.oddlabs.tt.client.viewer.WorldStarter;
import com.oddlabs.tt.client.viewer.WorldViewer;
import com.oddlabs.tt.gui.GUIRoot;
import com.oddlabs.tt.gui.MessageForm;
import com.oddlabs.tt.net.Client;
import com.oddlabs.tt.net.ConfigurationListener;
import com.oddlabs.tt.net.GameNetwork;
import com.oddlabs.tt.net.LoadCallbackFactory;
import com.oddlabs.tt.net.Server;
import com.oddlabs.tt.procedural.landscape.IslandGenerator;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.util.Utils;
import java.net.InetAddress;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Orchestrates game startup, network server and client creation, and world session bootstrapping.
public final class MatchLauncher {

  private MatchLauncher() {}

  public static void completeGameSetup(WorldViewer worldViewer) {
    worldViewer.getGUIRoot().pushDelegate(worldViewer.getDelegate());
    worldViewer
        .getAudioManager()
        .setMusic(AudioRegistry.getMusic(worldViewer.getLocalPlayer().getPlayerInfo().tribe()), 10f);
  }

  /// Default world initialization action attaching standard game-over triggers and setting up presentation.
  public static final class DefaultWorldInitAction implements WorldInitAction {
    @Override
    public void run(WorldViewer viewer) {
      new GameOverTrigger(viewer);
      completeGameSetup(viewer);
    }
  }

  public static GameNetwork joinGame(
      Peer peer,
      GUIRoot guiRoot,
      ScreenManager screenManager,
      int hostId,
      MultiplayerLobby owner,
      MultiplayerGameInfo inGameInfo) {
    Game game = inGameInfo.getGame();
    int initialUnitCount = peer.getRules().player().initialUnitCount();
    WorldParameters worldParams = new WorldParameters(game.mapcode(), initialUnitCount, game.maxUnitCount());
    var matchmakingClient = peer.getNetwork().getMatchmakingClient();
    var chatHub = peer.getNetwork().getChatHub();
    var networkSelector = peer.getNetwork().getSelector();
    LoadCallbackFactory starterFactory =
        createStarterFactory(worldParams, inGameInfo, new DefaultWorldInitAction(), peer, screenManager);
    Client client =
        new Client(
            null,
            networkSelector,
            matchmakingClient,
            chatHub,
            Client.LobbyConfig.tunnelled(hostId, initialUnitCount),
            starterFactory);
    GameNetwork gameNetwork = new GameNetwork(null, client);
    ConnectingForm connectingForm =
        new ConnectingForm(gameNetwork, guiRoot, owner, screenManager, peer.getAudioManager());
    client.setConfigurationListener(connectingForm);
    guiRoot.addModalForm(connectingForm);
    return gameNetwork;
  }

  public static GameNetwork startNewGame(
      Peer peer,
      GUIRoot guiRoot,
      ScreenManager screenManager,
      @Nullable MultiplayerLobby owner,
      WorldParameters worldParams,
      InGameInfo inGameInfo,
      WorldInitAction initAction,
      IslandConfig islandConfig,
      String[] aiNames) {
    boolean multiplayer = inGameInfo.isMultiplayer();
    Game game = inGameInfo instanceof MultiplayerGameInfo mpInfo ? mpInfo.getGame() : null;
    InetAddress address = multiplayer ? null : Utils.getLoopbackAddress();
    var matchmakingClient = peer.getNetwork().getMatchmakingClient();
    var chatHub = peer.getNetwork().getChatHub();
    var networkSelector = peer.getNetwork().getSelector();
    final long deterministicSeed = peer.getEventQueue().getHighPrecisionManager().getTick();
    final Server server =
        new Server(
            networkSelector, matchmakingClient, game, address, islandConfig, multiplayer, aiNames, deterministicSeed);
    LoadCallbackFactory starterFactory = createStarterFactory(worldParams, inGameInfo, initAction, peer, screenManager);
    int initialUnitCount = peer.getRules().player().initialUnitCount();
    Client client =
        new Client(
            server::close,
            networkSelector,
            matchmakingClient,
            chatHub,
            Client.LobbyConfig.local(initialUnitCount),
            starterFactory);
    GameNetwork gameNetwork = new GameNetwork(server, client);
    if (multiplayer) {
      ConnectingForm connectingForm =
          new ConnectingForm(gameNetwork, guiRoot, owner, screenManager, peer.getAudioManager());
      client.setConfigurationListener(connectingForm);
      guiRoot.addModalForm(connectingForm);
    } else {
      client.setConfigurationListener(
          new ConfigurationListener() {
            @Override
            public void connectedWithoutGame(Client client, IslandConfig config, int player_slot) {
              assert player_slot == 0 : "player_slot must be 0";
            }

            @Override
            public void setPlayers(List<PlayerSlot> players) {}

            @Override
            public void connectionLost() {
              guiRoot.addModalForm(new MessageForm(guiRoot, ConnectingForm.i18n("connection_lost")));
            }

            @Override
            public void gameStarted(LoadCallback<?, ?> loadCallback) {
              ProgressForm.Mode mode =
                  inGameInfo.showLoadingHints() ? ProgressForm.Mode.GAME_LOAD : ProgressForm.Mode.TUTORIAL;
              ProgressForm.setProgressForm(
                  gameNetwork.getClient().getNetwork(), screenManager, peer.getAudioManager(), loadCallback, mode);
            }
          });
    }
    return gameNetwork;
  }

  private static LoadCallbackFactory createStarterFactory(
      WorldParameters worldParams,
      InGameInfo inGameInfo,
      WorldInitAction initAction,
      Peer peer,
      ScreenManager screenManager) {
    boolean legacySupplyPlacement = inGameInfo.useLegacySupplyPlacement() || AppConfig.LEGACY_DETERMINISTIC;
    BuildingFootprints footprints = peer.getSimulationData().tribeData().buildingFootprints();
    return (session_id, config, player_slots, unit_infos, player_slot) ->
        new WorldStarter(
            session_id,
            new IslandGenerator(config, legacySupplyPlacement, footprints),
            worldParams,
            player_slots,
            unit_infos,
            player_slot,
            inGameInfo,
            initAction,
            peer,
            screenManager);
  }
}
