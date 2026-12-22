package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.MatchmakingConstants;
import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import com.oddlabs.tt.simulation.player.UnitInfo;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Network client endpoint managing connection negotiation and game startup.
public final class Client {
  private enum State {
    CONNECTING,
    NEGOTIATING,
    CLOSED
  }

  private static final SerdeMessageCodec<LobbyCommand> COMMAND_CODEC = new SerdeMessageCodec<>(LobbyCommand.class);
  private static final SerdeMessageCodec<LobbyEvent> EVENT_CODEC = new SerdeMessageCodec<>(LobbyEvent.class);

  private final MessageChannel<LobbyCommand, LobbyEvent> connection;
  private final UnitInfo[] unit_infos;
  private final @Nullable LoadCallbackFactory starter_factory;
  private final @Nullable ChatHub chat_hub;
  private final NetworkSelector network;
  private final @Nullable Runnable cleanup_action;
  private State state = State.CONNECTING;

  private @Nullable IslandConfig islandConfig;
  private List<PlayerSlot> player_slots = List.of();
  private short player_slot = -1;
  private @Nullable ConfigurationListener configuration_listener;

  /// Endpoint and starting unit configuration for a pre-game lobby [Client].
  public record LobbyConfig(int hostId, int port, int initialUnitCount) {
    public LobbyConfig {
      if (hostId < -1) {
        throw new IllegalArgumentException("hostId must be >= -1, got " + hostId);
      }
      if (port < 0) {
        throw new IllegalArgumentException("port must be >= 0, got " + port);
      }
      if (initialUnitCount <= 0) {
        throw new IllegalArgumentException("initialUnitCount must be > 0, got " + initialUnitCount);
      }
    }

    public static LobbyConfig local(int initialUnitCount) {
      return local(NetConfig.DEFAULT_NET_PORT, initialUnitCount);
    }

    static LobbyConfig local(int port, int initialUnitCount) {
      return new LobbyConfig(-1, port, initialUnitCount);
    }

    public static LobbyConfig tunnelled(int hostId, int initialUnitCount) {
      if (hostId < 0) {
        throw new IllegalArgumentException("tunnelled hostId must be >= 0, got " + hostId);
      }
      return new LobbyConfig(hostId, NetConfig.DEFAULT_NET_PORT, initialUnitCount);
    }
  }

  public Client(
      @Nullable Runnable cleanup_action,
      NetworkSelector network,
      MatchmakingClient matchmaking_client,
      @Nullable ChatHub chat_hub,
      LobbyConfig config,
      @Nullable LoadCallbackFactory starter_factory) {
    this.cleanup_action = cleanup_action;
    this.network = network;
    this.chat_hub = chat_hub;
    this.starter_factory = starter_factory;
    this.unit_infos = new UnitInfo[MatchmakingConstants.MAX_PLAYERS];
    for (int i = 0; i < unit_infos.length; i++) {
      unit_infos[i] = new UnitInfo(false, false, 0, false, config.initialUnitCount(), 0, 0, 0);
    }
    ChannelHandler handler = new ChannelHandler();
    this.connection =
        config.hostId() != -1
            ? new TunnelledConnection<>(matchmaking_client, config.hostId(), COMMAND_CODEC, EVENT_CODEC, handler)
            : new FramedConnection<>(
                network,
                new InetSocketAddress(Utils.getLoopbackAddress(), config.port()),
                COMMAND_CODEC,
                EVENT_CODEC,
                handler,
                null);
  }

  public void setConfigurationListener(ConfigurationListener listener) {
    configuration_listener = listener;
  }

  public void setUnitInfo(int slot, UnitInfo unit_info) {
    this.unit_infos[slot] = unit_info;
  }

  public void resetSlotState(int slot, boolean open) {
    connection.send(new LobbyCommand.ResetSlotState(slot, open));
  }

  public void setPlayerSlot(
      int slot, SlotType slotType, Tribe tribe, int team, boolean ready, AIDifficulty aiDifficulty) {
    connection.send(new LobbyCommand.SetPlayerSlot(slot, slotType, tribe, team, ready, aiDifficulty));
  }

  public void startServer() {
    connection.send(new LobbyCommand.StartServer());
  }

  public void chat(String chat) {
    connection.send(new LobbyCommand.Chat(chat));
  }

  public void close() {
    if (state == State.CLOSED) {
      return;
    }
    state = State.CLOSED;
    connection.close();
    if (cleanup_action != null) {
      cleanup_action.run();
    }
  }

  public List<PlayerSlot> getPlayers() {
    return player_slots;
  }

  public NetworkSelector getNetwork() {
    return network;
  }

  private void chat(int playerSlot, String chat) {
    if (playerSlot >= 0 && playerSlot < player_slots.size() && chat_hub != null) {
      PlayerSlot slot = player_slots.get(playerSlot);
      String name = slot.getInfo() != null ? slot.getInfo().name() : "Player " + slot.getSlot();
      chat_hub.chat(new ChatMessage(name, chat, ChatMessage.Type.GAME_MENU));
    }
  }

  private void setWorldConfigAndPlayerSlot(@Nullable Game game, IslandConfig islandConfig, short playerSlot) {
    if (state != State.CONNECTING) {
      return;
    }
    state = State.NEGOTIATING;
    this.islandConfig = islandConfig;
    this.player_slot = playerSlot;
    if (configuration_listener != null) {
      if (game != null) {
        configuration_listener.connected(this, game, islandConfig, playerSlot);
      } else {
        configuration_listener.connectedWithoutGame(this, islandConfig, playerSlot);
      }
    }
  }

  private void startGame(int sessionId) {
    if (state != State.NEGOTIATING) {
      return;
    }
    close();
    LoadCallback<?, ?> starter =
        starter_factory != null
            ? starter_factory.createCallback(
                sessionId, Objects.requireNonNull(islandConfig), player_slots, Arrays.asList(unit_infos), player_slot)
            : null;
    if (starter != null && configuration_listener != null) {
      configuration_listener.gameStarted(starter);
    }
  }

  private void setPlayers(List<LobbyPlayerSlot> lobbySlots) {
    this.player_slots = lobbySlots.stream().map(LobbyPlayerSlot::toPlayerSlot).toList();
    if (configuration_listener != null) {
      configuration_listener.setPlayers(player_slots);
    }
  }

  private void handleEvent(LobbyEvent event) {
    switch (event) {
      case LobbyEvent.SetWorldConfigAndPlayerSlot config ->
          setWorldConfigAndPlayerSlot(config.game(), config.islandConfig(), config.playerSlot());
      case LobbyEvent.SetPlayers setPlayers -> setPlayers(setPlayers.players());
      case LobbyEvent.StartGame startGame -> startGame(startGame.sessionId());
      case LobbyEvent.Chat chat -> chat(chat.playerSlot(), chat.text());
    }
  }

  private void handleError() {
    if (configuration_listener != null) {
      configuration_listener.connectionLost();
    }
    close();
  }

  private final class ChannelHandler implements MessageChannelHandler<LobbyCommand, LobbyEvent> {
    @Override
    public void handle(MessageChannel<LobbyCommand, LobbyEvent> channel, LobbyEvent event) {
      handleEvent(event);
    }

    @Override
    public void error(MessageChannel<LobbyCommand, LobbyEvent> conn, IOException e) {
      handleError();
    }
  }
}
