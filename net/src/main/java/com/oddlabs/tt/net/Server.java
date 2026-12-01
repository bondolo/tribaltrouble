package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.MatchmakingConstants;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.net.ConnectionListener;
import com.oddlabs.net.ConnectionListenerInterface;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SocketConnectionListener;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.Utils;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.ResourceBundle;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/// Network server host managing client connections and slot allocation.
public final class Server implements ConnectionListenerInterface<InetAddress> {
  private static final Logger logger = Logger.getLogger(Server.class.getName());

  private static final SerdeMessageCodec<LobbyEvent> EVENT_CODEC = new SerdeMessageCodec<>(LobbyEvent.class);
  private static final SerdeMessageCodec<LobbyCommand> COMMAND_CODEC = new SerdeMessageCodec<>(LobbyCommand.class);

  private final PlayerSlot[] players;
  private final String[] ai_names;
  private final IslandConfig islandConfig;
  private final @Nullable Game game;
  private final SocketConnectionListener local_listener;
  private final Map<MessageChannel<LobbyEvent, LobbyCommand>, PlayerSlot> channelToSlot = new LinkedHashMap<>();
  private final Random random;
  private final @Nullable MatchmakingClient matchmaking_client;
  private @Nullable TunnelledConnectionListener tunnelled_listener;

  private boolean negotiating = true;
  private final boolean register_server;

  public Server(
      NetworkSelector network,
      @Nullable MatchmakingClient matchmaking_client,
      @Nullable Game game,
      @Nullable InetAddress ip,
      IslandConfig islandConfig,
      boolean register_server,
      String[] ai_names,
      long deterministicSeed) {
    this(
        network,
        matchmaking_client,
        game,
        ip,
        NetConfig.DEFAULT_NET_PORT,
        islandConfig,
        register_server,
        ai_names,
        deterministicSeed);
  }

  Server(
      NetworkSelector network,
      @Nullable MatchmakingClient matchmaking_client,
      @Nullable Game game,
      @Nullable InetAddress ip,
      int port,
      IslandConfig islandConfig,
      boolean register_server,
      String[] ai_names,
      long deterministicSeed) {
    this.local_listener = new SocketConnectionListener(network, new InetSocketAddress(ip, port), this);
    this.matchmaking_client = matchmaking_client;
    this.game = game;
    this.islandConfig = islandConfig;
    this.register_server = register_server;
    this.ai_names = ai_names;
    this.random = new Random(deterministicSeed);
    this.players =
        IntStream.range(0, MatchmakingConstants.MAX_PLAYERS)
            .mapToObj(i -> {
              PlayerSlot slot = new PlayerSlot(i);
              slot.setReady(i != 0);
              return slot;
            })
            .toArray(PlayerSlot[]::new);
  }

  int getPort() {
    return local_listener.getPort();
  }

  private int getNumClients() {
    return channelToSlot.size();
  }

  private void unregisterGame() {
    local_listener.close();
    if (tunnelled_listener != null) {
      tunnelled_listener.close();
    }
    if (register_server && matchmaking_client != null && matchmaking_client.isConnected()) {
      matchmaking_client.getInterface().unregisterGame();
    }
  }

  private void closeConnections() {
    var channels = List.copyOf(channelToSlot.keySet());
    channelToSlot.clear();
    for (var channel : channels) {
      channel.close();
    }
    negotiating = false;
  }

  public void close() {
    unregisterGame();
    closeConnections();
  }

  private int getNumReady() {
    return (int) channelToSlot.values().stream().filter(PlayerSlot::isReady).count();
  }

  @Override
  public void error(ConnectionListener listener, IOException e) {
    handleListenerError(e);
  }

  private void handleListenerError(IOException e) {
    logger.log(Level.WARNING, "Listener failed", e);
    close();
  }

  private void handleError(MessageChannel<LobbyEvent, LobbyCommand> channel, IOException e) {
    logger.log(Level.FINE, "Disconnecting client due to channel error", e);
    PlayerSlot slot = channelToSlot.get(channel);
    if (slot != null) {
      disconnectChannel(channel);
      if (negotiating) {
        resetSlotState(slot, true);
      }
    }
  }

  private void disconnectChannel(MessageChannel<LobbyEvent, LobbyCommand> channel) {
    channelToSlot.remove(channel);
    channel.close();
  }

  private @Nullable MessageChannel<LobbyEvent, LobbyCommand> locateChannelForSlot(PlayerSlot playerSlot) {
    return channelToSlot.entrySet().stream()
        .filter(entry -> entry.getValue() == playerSlot)
        .map(Map.Entry::getKey)
        .findFirst()
        .orElse(null);
  }

  private void resetSlotState(PlayerSlot clientSlot, int slot, boolean open) {
    if (!canControlSlot(clientSlot, slot)) {
      return;
    }
    resetSlotState(players[slot], open);
  }

  private void resetSlotState(PlayerSlot clientSlot, boolean open) {
    clientSlot.setType(open ? SlotType.OPEN : SlotType.CLOSED);
    clientSlot.setInfo(null);
    clientSlot.setHostId(null);
    clientSlot.setRating(0);
    clientSlot.setReady(true);
    clientSlot.setAIDifficulty(AIDifficulty.NONE);
    var playerChannel = locateChannelForSlot(clientSlot);
    if (playerChannel != null) {
      disconnectChannel(playerChannel);
    }
    broadcastPlayers(true);
  }

  private boolean canControlSlot(PlayerSlot clientSlot, int slot) {
    int clientSlotIdx = clientSlot.getSlot();
    return slot >= 0 && slot < players.length && negotiating && (clientSlotIdx == 0 || clientSlotIdx == slot);
  }

  private void startServer(PlayerSlot slot) {
    if (!canControlSlot(slot, 0) || getNumReady() != getNumClients()) {
      return;
    }
    negotiating = false;
    unregisterGame();
    broadcastInits();
  }

  private void setPlayerSlot(
      PlayerSlot clientSlot,
      int slot,
      SlotType slotType,
      Tribe tribe,
      int team,
      boolean ready,
      AIDifficulty aiDifficulty) {
    if (slot < 0 || slot >= players.length || !PlayerSlot.isValidType(slotType)) {
      return;
    }
    int clientSlotIdx = clientSlot.getSlot();
    if (!canControlSlot(clientSlot, slot) || (clientSlotIdx == slot && slotType != SlotType.HUMAN)) {
      return;
    }
    PlayerSlot playerSlot = players[slot];
    var playerChannel = locateChannelForSlot(playerSlot);
    if (playerChannel != null && slotType != SlotType.HUMAN) {
      disconnectChannel(playerChannel);
    }
    String name;
    if (slotType == SlotType.AI) {
      name = ai_names[slot];
    } else {
      PlayerInfo info = playerSlot.getInfo();
      name = info != null ? info.name() : "Player";
    }
    PlayerInfo playerInfo = new PlayerInfo(team, tribe, name);
    boolean resetReady =
        playerSlot.getInfo() == null
            || slotType != playerSlot.getType()
            || aiDifficulty != playerSlot.getAIDifficulty()
            || !playerInfo.equals(playerSlot.getInfo());
    playerSlot.setType(slotType);
    playerSlot.setAIDifficulty(aiDifficulty);
    playerSlot.setInfo(playerInfo);
    playerSlot.setReady(slotType != SlotType.HUMAN || ready);
    broadcastPlayers(resetReady);
  }

  private void resetReady() {
    int numHumans = 0;
    for (PlayerSlot playerSlot : players) {
      if (playerSlot.getType() == SlotType.HUMAN) {
        numHumans++;
      }
    }
    if (numHumans > 1) {
      for (PlayerSlot playerSlot : players) {
        if (playerSlot.getType() == SlotType.HUMAN) {
          playerSlot.setReady(false);
        }
      }
    }
  }

  private void broadcastPlayers(boolean resetReady) {
    if (resetReady) {
      resetReady();
    }
    List<LobbyPlayerSlot> snapshots = Arrays.stream(players).map(LobbyPlayerSlot::fromPlayerSlot).toList();
    var event = new LobbyEvent.SetPlayers(snapshots);
    channelToSlot.keySet().forEach(channel -> channel.send(event));
  }

  private void chat(PlayerSlot playerSlot, String chat) {
    var event = new LobbyEvent.Chat(playerSlot.getSlot(), chat);
    channelToSlot.keySet().forEach(channel -> channel.send(event));
  }

  private void broadcastInits() {
    channelToSlot
        .keySet()
        .forEach(channel -> {
          int sessionId = random.nextInt();
          channel.send(new LobbyEvent.StartGame(sessionId));
        });
  }

  private short locateAvailableSlot() {
    return (short)
        IntStream.range(0, players.length).filter(i -> players[i].getType() == SlotType.OPEN).findFirst().orElse(-1);
  }

  private static com.oddlabs.matchmaking.Game toLegacyGame(Game game) {
    return new com.oddlabs.matchmaking.Game(
        game.name(),
        (byte) game.size().ordinal(),
        (byte) game.terrainType().ordinal(),
        game.hills(),
        game.trees(),
        game.supplies(),
        game.rated(),
        (byte) game.gamespeed().ordinal(),
        game.mapcode(),
        game.randomStartPos(),
        game.maxUnitCount());
  }

  @Override
  public void incomingConnection(ConnectionListener connectionListener, InetAddress remoteAddress) {
    logger.fine(() -> "Incoming host connection from " + remoteAddress);
    short availableSlot = locateAvailableSlot();
    if (!negotiating || availableSlot == -1 || !remoteAddress.isLoopbackAddress()) {
      logger.info(() ->
          "Rejecting incoming connection: negotiating="
              + negotiating
              + ", availableSlot="
              + availableSlot
              + ", remoteAddress="
              + remoteAddress);
      connectionListener.rejectConnection();
      return;
    }
    if (register_server && matchmaking_client != null) {
      tunnelled_listener = new TunnelledConnectionListener(matchmaking_client, new TunnelListener());
      if (game != null) {
        matchmaking_client.getInterface().registerGame(toLegacyGame(game));
      }
    }
    Profile profile = matchmaking_client != null ? matchmaking_client.getProfile() : null;
    String name =
        profile != null
            ? profile.getNick()
            : Utils.getBundleString(ResourceBundle.getBundle(MatchmakingClient.class.getName()), "player");
    int rating = profile != null ? profile.getRating() : 0;
    Integer hostId =
        matchmaking_client != null && matchmaking_client.getLocalAddress() != null
            ? matchmaking_client.getLocalAddress().getHostID()
            : null;
    PlayerSlot playerSlot = initializeHumanSlot(availableSlot, name, rating, hostId);
    var channel = local_listener.acceptFramedConnection(EVENT_CODEC, COMMAND_CODEC, _ -> new ClientHandler(playerSlot));
    acceptClientChannel(channel, playerSlot, availableSlot);
  }

  private void incomingTunnel(TunnelIdentifier identifier) {
    logger.fine(() -> "Incoming tunnel connection from " + identifier);
    short availableSlot = locateAvailableSlot();
    if (!negotiating
        || availableSlot == -1
        || (game != null && game.rated() && identifier.profile().getWins() < GameSession.MIN_WINS_FOR_RANKING)) {
      logger.info(() ->
          "Rejecting incoming tunnel: negotiating="
              + negotiating
              + ", availableSlot="
              + availableSlot
              + ", identifier="
              + identifier);
      if (tunnelled_listener != null) {
        tunnelled_listener.rejectConnection();
      }
      return;
    }
    PlayerSlot playerSlot =
        initializeHumanSlot(
            availableSlot,
            identifier.profile().getNick(),
            identifier.profile().getRating(),
            identifier.address().getHostID());
    var channel = tunnelled_listener.accept(EVENT_CODEC, COMMAND_CODEC, _ -> new ClientHandler(playerSlot));
    acceptClientChannel(channel, playerSlot, availableSlot);
  }

  private PlayerSlot initializeHumanSlot(short availableSlot, String name, int rating, @Nullable Integer hostId) {
    PlayerSlot playerSlot = players[availableSlot];
    int maxTeams = game != null && game.rated() ? 2 : MatchmakingConstants.MAX_PLAYERS;
    Tribe tribe = Tribe.values()[random.nextInt(Tribe.values().length)];
    PlayerInfo playerInfo = new PlayerInfo(availableSlot % maxTeams, tribe, name);
    playerSlot.setType(SlotType.HUMAN);
    playerSlot.setAIDifficulty(AIDifficulty.NONE);
    playerSlot.setInfo(playerInfo);
    playerSlot.setRating(rating);
    playerSlot.setHostId(hostId);
    playerSlot.setReady(false);
    return playerSlot;
  }

  private void acceptClientChannel(
      MessageChannel<LobbyEvent, LobbyCommand> channel, PlayerSlot playerSlot, short availableSlot) {
    channelToSlot.put(channel, playerSlot);
    channel.send(new LobbyEvent.SetWorldConfigAndPlayerSlot(game, islandConfig, availableSlot));
    broadcastPlayers(true);
  }

  private final class TunnelListener implements TunnelledConnectionListener.Listener {
    @Override
    public void incomingTunnel(TunnelIdentifier identifier) {
      Server.this.incomingTunnel(identifier);
    }

    @Override
    public void error(IOException e) {
      handleListenerError(e);
    }
  }

  private final class ClientHandler implements MessageChannelHandler<LobbyEvent, LobbyCommand> {
    private final PlayerSlot playerSlot;

    ClientHandler(PlayerSlot playerSlot) {
      this.playerSlot = playerSlot;
    }

    @Override
    public void handle(MessageChannel<LobbyEvent, LobbyCommand> channel, LobbyCommand command) {
      switch (command) {
        case LobbyCommand.ResetSlotState reset -> resetSlotState(playerSlot, reset.slot(), reset.open());
        case LobbyCommand.SetPlayerSlot set ->
            setPlayerSlot(
                playerSlot, set.slot(), set.slotType(), set.tribe(), set.team(), set.ready(), set.aiDifficulty());
        case LobbyCommand.StartServer _ -> startServer(playerSlot);
        case LobbyCommand.Chat chat -> chat(playerSlot, chat.text());
      }
    }

    @Override
    public void error(MessageChannel<LobbyEvent, LobbyCommand> channel, IOException e) {
      handleError(channel, e);
    }
  }
}
