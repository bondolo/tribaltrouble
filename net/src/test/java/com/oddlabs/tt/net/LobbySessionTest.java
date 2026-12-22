package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.net.NetworkSelector;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import com.oddlabs.tt.simulation.player.UnitInfo;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Verifies pre-game lobby [Server] and [Client] negotiation, slot configuration, chat, and start-game handoff.
@NullMarked
@Timeout(15)
final class LobbySessionTest {
  private static final long IO_TIMEOUT_NANOS = 5_000_000_000L;
  private static final int INITIAL_UNIT_COUNT = TestWorlds.loadSimulationData().rules().player().initialUnitCount();
  private static final String[] AI_NAMES = {"Bot0", "Bot1", "Bot2", "Bot3", "Bot4", "Bot5"};

  private static void tickUntil(NetworkSelector network, BooleanSupplier condition)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + IO_TIMEOUT_NANOS;
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      network.tick();
      Thread.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "Timed out waiting for lobby condition");
  }

  private record CapturedStart(
      int sessionId,
      IslandConfig islandConfig,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      short playerSlot) {}

  @Test
  void singlePlayerImmediateSlotSetupAndStartGame() throws Exception {
    IslandConfig expectedConfig = new IslandConfig(Terrain.NATIVE, 256, 0.5f, 0.75f, 0.25f, 42);
    try (Network network = new Network(new NetworkSelector())) {
      NetworkSelector selector = network.getSelector();
      Server server =
          new Server(
              selector,
              network.getMatchmakingClient(),
              null,
              Utils.getLoopbackAddress(),
              0,
              expectedConfig,
              false,
              AI_NAMES,
              1234L);
      AtomicReference<CapturedStart> startedRef = new AtomicReference<>();
      AtomicReference<IslandConfig> connectedConfigRef = new AtomicReference<>();
      AtomicReference<Integer> connectedSlotRef = new AtomicReference<>();
      AtomicBoolean connectionLost = new AtomicBoolean();
      AtomicBoolean connectedWithoutGame = new AtomicBoolean();
      List<List<PlayerSlot>> playerUpdates = new ArrayList<>();

      UnitInfo customUnitInfo = new UnitInfo(true, true, 1, true, 12, 3, 4, 5);
      LoadCallback<Object, String> expectedCallback = _ -> "loaded";
      AtomicReference<LoadCallback<?, ?>> startedCallbackRef = new AtomicReference<>();
      LoadCallbackFactory factory =
          (sessionId, config, slots, unitInfos, slot) -> {
            startedRef.set(new CapturedStart(sessionId, config, slots, unitInfos, slot));
            return expectedCallback;
          };

      Client client =
          new Client(
              server::close,
              selector,
              network.getMatchmakingClient(),
              network.getChatHub(),
              Client.LobbyConfig.local(server.getPort(), INITIAL_UNIT_COUNT),
              factory);
      try {
        client.setConfigurationListener(
            new ConfigurationListener() {
              @Override
              public void connectedWithoutGame(Client c, IslandConfig config, int playerSlot) {
                connectedWithoutGame.set(true);
                connectedConfigRef.set(config);
                connectedSlotRef.set(playerSlot);
              }

              @Override
              public void setPlayers(List<PlayerSlot> players) {
                playerUpdates.add(players);
              }

              @Override
              public void gameStarted(LoadCallback<?, ?> loadCallback) {
                startedCallbackRef.set(loadCallback);
              }

              @Override
              public void connectionLost() {
                connectionLost.set(true);
              }
            });
        client.setUnitInfo(0, customUnitInfo);
        client.setPlayerSlot(0, SlotType.HUMAN, Tribe.VIKINGS, 0, true, AIDifficulty.NONE);
        client.setPlayerSlot(1, SlotType.AI, Tribe.NATIVES, 1, true, AIDifficulty.HARD);
        client.startServer();

        tickUntil(selector, () -> startedCallbackRef.get() != null || connectionLost.get());

        assertFalse(connectionLost.get(), "Unexpected connectionLost");
        assertSame(expectedCallback, startedCallbackRef.get());
        assertTrue(connectedWithoutGame.get());
        assertEquals(expectedConfig, connectedConfigRef.get());
        assertEquals(0, connectedSlotRef.get());
        assertFalse(playerUpdates.isEmpty());

        CapturedStart started = startedRef.get();
        assertNotNull(started);
        assertEquals(expectedConfig, started.islandConfig());
        assertEquals((short) 0, started.playerSlot());
        assertEquals(customUnitInfo, started.unitInfos().get(0));
        assertEquals(SlotType.HUMAN, started.playerSlots().get(0).getType());
        assertEquals(Tribe.VIKINGS, started.playerSlots().get(0).getInfo().tribe());
        assertEquals(SlotType.AI, started.playerSlots().get(1).getType());
        assertEquals(AIDifficulty.HARD, started.playerSlots().get(1).getAIDifficulty());
        assertEquals("Bot1", started.playerSlots().get(1).getInfo().name());
      } finally {
        client.close();
        server.close();
      }
    }
  }

  @Test
  void multiplayerNegotiationResetSlotChatAndStart() throws Exception {
    Game expectedGame =
        new Game(
            "Lobby Test",
            MapSize.MEDIUM,
            Terrain.VIKING,
            (byte) 4,
            (byte) 5,
            (byte) 6,
            false,
            GameSpeed.FAST,
            "SEED-99",
            0.5f,
            250);
    IslandConfig expectedConfig = new IslandConfig(Terrain.VIKING, 512, 0.4f, 0.5f, 0.6f, 99);
    try (Network network = new Network(new NetworkSelector())) {
      NetworkSelector selector = network.getSelector();
      List<ChatMessage> chatMessages = new ArrayList<>();
      network.getChatHub().addListener(chatMessages::add);

      Server server =
          new Server(
              selector,
              network.getMatchmakingClient(),
              expectedGame,
              Utils.getLoopbackAddress(),
              0,
              expectedConfig,
              false,
              AI_NAMES,
              5678L);
      AtomicReference<@Nullable Game> connectedGameRef = new AtomicReference<>();
      AtomicReference<IslandConfig> connectedConfigRef = new AtomicReference<>();
      AtomicReference<CapturedStart> startedRef = new AtomicReference<>();
      AtomicBoolean connectionLost = new AtomicBoolean();
      List<PlayerSlot> latestSlots = new ArrayList<>();

      LoadCallback<Object, String> expectedCallback = _ -> "mp-loaded";
      AtomicReference<LoadCallback<?, ?>> startedCallbackRef = new AtomicReference<>();
      LoadCallbackFactory factory =
          (sessionId, config, slots, unitInfos, slot) -> {
            startedRef.set(new CapturedStart(sessionId, config, slots, unitInfos, slot));
            return expectedCallback;
          };

      Client client =
          new Client(
              server::close,
              selector,
              network.getMatchmakingClient(),
              network.getChatHub(),
              Client.LobbyConfig.local(server.getPort(), INITIAL_UNIT_COUNT),
              factory);
      try {
        client.setConfigurationListener(
            new ConfigurationListener() {
              @Override
              public void connected(Client c, Game game, IslandConfig config, int playerSlot) {
                connectedGameRef.set(game);
                connectedConfigRef.set(config);
              }

              @Override
              public void setPlayers(List<PlayerSlot> players) {
                latestSlots.clear();
                latestSlots.addAll(players);
              }

              @Override
              public void gameStarted(LoadCallback<?, ?> loadCallback) {
                startedCallbackRef.set(loadCallback);
              }

              @Override
              public void connectionLost() {
                connectionLost.set(true);
              }
            });

        tickUntil(selector, () -> connectedGameRef.get() != null && !latestSlots.isEmpty());
        assertEquals(expectedGame, connectedGameRef.get());
        assertEquals(expectedConfig, connectedConfigRef.get());

        int countBeforeAi = latestSlots.size();
        assertTrue(countBeforeAi >= 2);
        client.setPlayerSlot(1, SlotType.AI, Tribe.VIKINGS, 1, true, AIDifficulty.NORMAL);
        tickUntil(selector, () -> latestSlots.get(1).getType() == SlotType.AI);
        assertEquals(AIDifficulty.NORMAL, latestSlots.get(1).getAIDifficulty());

        client.resetSlotState(1, false);
        tickUntil(selector, () -> latestSlots.get(1).getType() == SlotType.CLOSED);

        client.chat("gl hf ⚔");
        tickUntil(selector, () -> !chatMessages.isEmpty());
        assertEquals(ChatMessage.Type.GAME_MENU, chatMessages.getFirst().type());
        assertEquals("gl hf ⚔", chatMessages.getFirst().message());

        client.setPlayerSlot(0, SlotType.HUMAN, Tribe.NATIVES, 0, true, AIDifficulty.NONE);
        client.setPlayerSlot(2, SlotType.AI, Tribe.VIKINGS, 1, true, AIDifficulty.EASY);
        client.startServer();

        tickUntil(selector, () -> startedCallbackRef.get() != null || connectionLost.get());
        assertFalse(connectionLost.get(), "Unexpected connectionLost");
        assertSame(expectedCallback, startedCallbackRef.get());
        CapturedStart started = startedRef.get();
        assertNotNull(started);
        assertEquals(expectedConfig, started.islandConfig());
        assertEquals(SlotType.CLOSED, started.playerSlots().get(1).getType());
        assertEquals(SlotType.AI, started.playerSlots().get(2).getType());
      } finally {
        client.close();
        server.close();
      }
    }
  }
}
