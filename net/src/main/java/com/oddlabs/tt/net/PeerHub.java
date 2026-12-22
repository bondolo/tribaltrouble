package com.oddlabs.tt.net;

import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.router.Router;
import com.oddlabs.router.SessionID;
import com.oddlabs.router.SessionInfo;
import com.oddlabs.router.wire.RouterEvent;
import com.oddlabs.router.wire.RouterPacket;
import com.oddlabs.tt.base.animation.Animated;
import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.animation.SimulationClock;
import com.oddlabs.tt.base.event.StateChecksum;
import com.oddlabs.tt.base.util.Utils;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerCommand;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Manages networking connections, peers, message routing, and synchronization between players in a multiplayer
/// session.
public final class PeerHub implements Animated, ChatSender {
  private static final Logger logger = Logger.getLogger(PeerHub.class.getName());
  private static final String ROUTER_ADDRESS = "127.0.0.1";
  private static final SerdeMessageCodec<PlayerCommand> COMMAND_CODEC = new SerdeMessageCodec<>(PlayerCommand.class);
  private static final SerdeMessageCodec<PeerHubMessage> PEER_MESSAGE_CODEC =
      new SerdeMessageCodec<>(PeerHubMessage.class);
  public static final ResourceBundle bundle = ResourceBundle.getBundle(PeerHub.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  public static final String SYSTEM_NAME = i18n("system_name");

  private static final int MILLISECONDS_PER_HEARTBEAT = 60;
  private static final int CLIENT_MAX_DELAY_MILLIS = 60;
  private static final int MAX_CATCHUP_TICKS_PER_STEP = 8;
  private static final float FREE_QUIT_TIME = 120f;
  public static final int DEFAULT_TICKS_PER_CHECKSUM = (int) (10 / AnimationManager.ANIMATION_SECONDS_PER_TICK);
  private static final int TICKS_PER_STATUS_UPDATE = (int) (20 / AnimationManager.ANIMATION_SECONDS_PER_TICK);

  private final StateChecksum checksum = new StateChecksum();
  private final int num_participants;
  private final @Nullable Peer[] peer_index_to_peer;
  private final Map<Player, Peer> player_to_peer = new LinkedHashMap<>();
  private final Set<Player> nonhuman_players;
  private final RouterClient router_client;
  private final @Nullable Router router;
  private final @Nullable BeaconListener beacon_listener;
  private final @Nullable MatchmakingClient matchmaking_client;
  private final @Nullable ChatHub chat_hub;
  private final Player local_player;
  private final AnimationManager manager;
  private final boolean is_multiplayer;
  private final StallHandler stall_handler;
  private final int ticks_per_checksum;
  private final @Nullable Predicate<String> ignore_filter;

  private int pause_ticks;
  private int server_millis;
  private int paused;
  private boolean is_synchronized;

  public PeerHub(
      AnimationManager manager,
      boolean is_multiplayer,
      Player local_player,
      List<PlayerSlot> player_slots,
      NetworkSelector network,
      @Nullable BeaconListener beacon_listener,
      @Nullable MatchmakingClient matchmaking_client,
      @Nullable ChatHub chat_hub,
      @Nullable Predicate<String> ignore_filter,
      SessionID session_id,
      StallHandler stall_handler) {
    this(
        manager,
        is_multiplayer,
        local_player,
        player_slots,
        network,
        beacon_listener,
        matchmaking_client,
        chat_hub,
        ignore_filter,
        session_id,
        stall_handler,
        null,
        -1,
        DEFAULT_TICKS_PER_CHECKSUM);
  }

  public PeerHub(
      AnimationManager manager,
      boolean is_multiplayer,
      Player local_player,
      List<PlayerSlot> player_slots,
      NetworkSelector network,
      @Nullable BeaconListener beacon_listener,
      @Nullable MatchmakingClient matchmaking_client,
      @Nullable ChatHub chat_hub,
      @Nullable Predicate<String> ignore_filter,
      SessionID session_id,
      StallHandler stall_handler,
      @Nullable String router_address,
      int router_port,
      int ticks_per_checksum) {
    if (ticks_per_checksum < 1) {
      throw new IllegalArgumentException("ticks_per_checksum must be >= 1: " + ticks_per_checksum);
    }
    this.ticks_per_checksum = ticks_per_checksum;
    this.stall_handler = stall_handler;
    this.local_player = local_player;
    this.beacon_listener = beacon_listener;
    this.matchmaking_client = matchmaking_client;
    this.chat_hub = chat_hub;
    this.ignore_filter = ignore_filter;
    this.is_multiplayer = is_multiplayer;
    this.manager = manager;

    List<Peer> peer_index_to_peer_list = new ArrayList<>();
    Set<Player> nonhumanPlayers = new HashSet<>();
    List<Player> players = local_player.getWorld().getPlayers();
    int local_peer_index = -1;
    RouterHandler routerHandler = new HubRouterHandler();
    if (router_port > 0) {
      this.router = null;
      String host = router_address != null ? router_address : ROUTER_ADDRESS;
      this.router_client = new RouterClient(network, host, router_port, routerHandler);
    } else if (!is_multiplayer) {
      this.router =
          new Router(
              network,
              com.oddlabs.util.Utils.getLoopbackAddress(),
              0,
              Logger.getAnonymousLogger(),
              (IOException e) -> {
                throw new IllegalStateException("Local router failed", e);
              });
      this.router_client = new RouterClient(network, routerHandler, router.getPort());
    } else {
      this.router = null;
      this.router_client = new RouterClient(network, ROUTER_ADDRESS, routerHandler);
    }
    for (short i = 0; i < players.size(); i++) {
      Player player = players.get(i);
      boolean is_peer = player_slots.get(i).isNetworkPeer();
      if (!is_peer) {
        nonhumanPlayers.add(player);
        continue;
      }
      logger.log(Level.INFO, "index {0} contains player {1}", new Object[] {i, player});
      final int peer_index = peer_index_to_peer_list.size();
      Peer peer = new Peer(this, peer_index, player);
      if (player == local_player) {
        local_peer_index = peer_index;
      }
      peer_index_to_peer_list.add(peer);
      player_to_peer.put(player, peer);
    }
    this.nonhuman_players = Set.copyOf(nonhumanPlayers);
    this.peer_index_to_peer = peer_index_to_peer_list.toArray(Peer[]::new);
    this.num_participants = peer_index_to_peer.length;
    if (local_peer_index >= 0) {
      local_player.bindCommandExecutor(this::sendPlayerCommand);
    }
    manager.registerAnimation(this);
    router_client.connect(session_id, new SessionInfo(num_participants, MILLISECONDS_PER_HEARTBEAT), local_peer_index);
  }

  private void sendPlayerCommand(PlayerCommand command) {
    if (isWaitingForAck()) {
      return;
    }
    try {
      SerdePayload payload = COMMAND_CODEC.encodePayload(command);
      router_client.send(new RouterPacket.RelayGameStatePayload(payload));
    } catch (IOException e) {
      routerFailed(e);
    }
  }

  private void handleRouterEvent(RouterEvent event) {
    switch (event) {
      case RouterEvent.Start() -> start();
      case RouterEvent.Heartbeat(int millis) -> heartbeat(millis);
      case RouterEvent.ReceiveGameStatePayload(int clientId, int millis, SerdePayload payload) ->
          receiveGameStatePayload(clientId, millis, payload);
      case RouterEvent.ReceivePeerPayload(int clientId, SerdePayload payload) -> receivePeerPayload(clientId, payload);
      case RouterEvent.PlayerDisconnected(int clientId, boolean checksumError) ->
          playerDisconnected(clientId, checksumError);
      case RouterEvent.UnsupportedProtocolVersion(int expectedVersion, int actualVersion) ->
          routerFailed(
              new IOException(
                  "Unsupported router protocol version: " + actualVersion + " (expected " + expectedVersion + ")"));
    }
  }

  private void routerFailed(Exception e) {
    logger.log(Level.WARNING, "Router failed with exception", e);
    closeNetwork();
    stall_handler.peerhubFailed();
  }

  private void routerClosed() {
    logger.info("Router closed the connection");
    closeNetwork();
    stall_handler.peerhubFailed();
  }

  private final class HubRouterHandler implements RouterHandler {
    @Override
    public void handleRouterEvent(RouterEvent event) {
      PeerHub.this.handleRouterEvent(event);
    }

    @Override
    public void routerFailed(Exception e) {
      PeerHub.this.routerFailed(e);
    }

    @Override
    public void routerClosed() {
      PeerHub.this.routerClosed();
    }
  }

  private void heartbeat(int millis) {
    if (millis < server_millis) {
      routerFailed(new IOException("Invalid time received: " + millis + " (tick currently at " + getTick() + ")"));
      return;
    }
    server_millis = millis;
  }

  private void receivePeerPayload(int clientId, SerdePayload payload) {
    Peer peer = getPeerFromClientID(clientId);
    if (peer == null) {
      routerFailed(new IOException("Invalid client_id received: " + clientId));
      return;
    }
    try {
      PeerHubMessage message = PEER_MESSAGE_CODEC.decodePayload(payload);
      peer.handlePeerMessage(message);
    } catch (IOException e) {
      peerDisconnected(peer, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
    }
  }

  private void receiveGameStatePayload(int clientId, int millis, SerdePayload payload) {
    if (millis < server_millis) {
      routerFailed(
          new IOException("Invalid time received for event: " + millis + " (tick currently at " + getTick() + ")"));
      return;
    }
    Peer peer = getPeerFromClientID(clientId);
    if (peer == null) {
      routerFailed(new IOException("Invalid client_id received: " + clientId));
      return;
    }
    server_millis = millis;
    try {
      PlayerCommand command = COMMAND_CODEC.decodePayload(payload);
      peer.addCommand(millisToTickCeil(millis), command);
    } catch (IOException e) {
      peerDisconnected(peer, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
    }
  }

  private void playerDisconnected(int client_id, boolean checksum_error) {
    Peer peer = getPeerFromClientID(client_id);
    if (peer == null) {
      return;
    }
    if (checksum_error) peerChecksumError(peer);
    else peerDisconnected(peer, "Peer disconnected");
  }

  private void peerChecksumError(Peer peer) {
    logger.log(Level.WARNING, "Disconnecting peer because of checksum mismatch: {0}", peer.getPlayerInfo().name());
    peerDisconnected(peer, "Checksum error");
  }

  private @Nullable Peer getPeerFromClientID(int client_id) {
    return (client_id >= 0 && client_id < peer_index_to_peer.length) ? peer_index_to_peer[client_id] : null;
  }

  private void start() {
    is_synchronized = true;
  }

  public boolean isSynchronized() {
    return is_synchronized;
  }

  private @Nullable Peer locatePeerFromPlayer(Player player) {
    return player_to_peer.get(player);
  }

  public boolean isAlive(Player player) {
    return (nonhuman_players.contains(player) || locatePeerFromPlayer(player) != null) && player.isAlive();
  }

  private int millisToTickCeil(int millis) {
    return millisToTick(millis + (int) AnimationManager.ANIMATION_MILLISECONDS_PER_TICK - 1);
  }

  private int millisToTick(int millis) {
    return (int) (millis / AnimationManager.ANIMATION_MILLISECONDS_PER_TICK) - pause_ticks;
  }

  @Override
  public void animate(float dt) {
    doAnimate(dt);
  }

  private void doAnimate(float dt) {
    if (router != null) router.process();
    int server_tick = millisToTick(server_millis);
    if (!is_synchronized || getTick() == server_tick) {
      processStall();
    } else {
      if (!isPaused()) {
        doTick();
        int min_tick = millisToTick(server_millis - MILLISECONDS_PER_HEARTBEAT - CLIENT_MAX_DELAY_MILLIS);
        int catchupCount = 0;
        while (getTick() < min_tick && catchupCount < MAX_CATCHUP_TICKS_PER_STEP) {
          doTick();
          catchupCount++;
        }
      } else pause_ticks++;
    }
  }

  private int getTick() {
    return local_player.getWorld().getTick();
  }

  private void doTick() {
    stall_handler.stopStall();
    if (getFreeQuitTicksLeft(local_player.getWorld()) == 0 && matchmaking_client != null) {
      matchmaking_client.notifyFreeQuitStop();
    }

    if (getTick() % TICKS_PER_STATUS_UPDATE == 0 && matchmaking_client != null && matchmaking_client.isConnected())
      sendStatusUpdate();

    for (Peer peer : peer_index_to_peer) {
      if (peer != null) {
        peer.executeEvents(getTick());
      }
    }
    local_player.getWorld().tick();
    if (getTick() % ticks_per_checksum == 0) sendChecksum();
  }

  /// {@return the number of simulation ticks between router checksum submissions}
  int getTicksPerChecksum() {
    return ticks_per_checksum;
  }

  private void sendChecksum() {
    checksum.update(getTick());
    checksum.update(local_player.getWorld().getChecksum());
    local_player.getWorld().getAnimationManagerGameTime().updateChecksum(checksum);
    local_player.getWorld().getAnimationManagerRealTime().updateChecksum(checksum);
    router_client.send(new RouterPacket.Checksum(checksum.getValue()));
  }

  public void setPaused(boolean p) {
    if (!is_multiplayer && p) paused++;
    else if (!is_multiplayer && !p) paused--;
  }

  public boolean isPaused() {
    return paused > 0;
  }

  private void sendStatusUpdate() {
    int[] status = new int[num_participants];
    for (int i = 0; i < status.length; i++) {
      Peer peer = getPeerFromClientID(i);
      if (peer != null) status[i] = peer.getPlayer().getStatus();
    }
    if (matchmaking_client != null) {
      matchmaking_client.updateGameStatus(getTick(), status);
    }
  }

  private void processStall() {
    stall_handler.processStall(getTick());
  }

  private void removePeerFromActiveList(Peer peer) {
    logger.log(Level.INFO, "Removing from active list: {0}", peer);
    peer_index_to_peer[peer.getPeerIndex()] = null;
    peer.getPlayer().getCommandDispatcher().execute(new PlayerCommand.SetPreferredGamespeed(null));
  }

  @Override
  public void updateChecksum(StateChecksum sum) {
    sum.update(getTick());
    sum.update(checksum.getValue());
  }

  private void peerDisconnected(Peer peer, String reason) {
    if (player_to_peer.remove(peer.getPlayer()) == null) return;
    removePeerFromActiveList(peer);
    String left_game_message = i18n("left_game", peer.getPlayerInfo().name(), reason);
    receiveChat(SYSTEM_NAME, left_game_message, false);
    if (getFreeQuitTicksLeft(local_player.getWorld()) >= 0 && matchmaking_client != null) {
      matchmaking_client.notifyGameQuit(peer.getPlayerInfo().name());
    }
  }

  @Override
  public void sendChat(String text, ChatMessage.Type type) {
    sendChat(text, type == ChatMessage.Type.TEAM);
  }

  private void sendChat(String text, boolean team_only) {
    SerdePayload payload;
    try {
      payload = encodePeerMessage(new PeerHubMessage.Chat(text, team_only));
    } catch (IOException e) {
      routerFailed(e);
      return;
    }
    if (!team_only) {
      router_client.send(new RouterPacket.RelayBroadcastPayload(payload));
      return;
    }
    int local_team = local_player.getPlayerInfo().team();
    for (Peer peer : player_to_peer.values()) {
      if (local_team == peer.getPlayerInfo().team()) {
        router_client.send(new RouterPacket.RelayTargetPayload(peer.getPeerIndex(), payload));
      }
    }
  }

  public void sendBeacon(float x, float y) {
    SerdePayload payload;
    try {
      payload = encodePeerMessage(new PeerHubMessage.Beacon(x, y));
    } catch (IOException e) {
      routerFailed(e);
      return;
    }
    int local_team = local_player.getPlayerInfo().team();
    for (Peer peer : player_to_peer.values()) {
      if (local_team == peer.getPlayerInfo().team()) {
        router_client.send(new RouterPacket.RelayTargetPayload(peer.getPeerIndex(), payload));
      }
    }
  }

  private static SerdePayload encodePeerMessage(PeerHubMessage message) throws IOException {
    return PEER_MESSAGE_CODEC.encodePayload(message);
  }

  public void receiveChat(String name, String text, boolean team) {
    if (chat_hub != null) {
      chat_hub.chat(new ChatMessage(name, text, team ? ChatMessage.Type.TEAM : ChatMessage.Type.NORMAL));
    }
  }

  void receiveBeacon(float x, float y, String owner) {
    if ((ignore_filter == null || !ignore_filter.test(owner)) && beacon_listener != null)
      beacon_listener.newBeacon(manager, local_player, x, y);
  }

  private void closeNetwork() {
    router_client.close();
    if (router != null) router.close();
    for (Peer peer : List.copyOf(player_to_peer.values())) {
      if (peer.getPlayer() != local_player) {
        peerDisconnected(peer, "Synchronization failed");
      }
    }
    stall_handler.stopStall();
    leaveGame();
  }

  public void close() {
    closeNetwork();
    manager.removeAnimation(this);
    logger.info("PeerHub closed");
  }

  private static int getFreeQuitTicksLeft(SimulationClock clock) {
    return (int) (FREE_QUIT_TIME / clock.getSecondsPerTick()) - clock.getTick();
  }

  public static float getFreeQuitTimeLeft(SimulationClock clock) {
    int left = getFreeQuitTicksLeft(clock);
    return left * AnimationManager.ANIMATION_SECONDS_PER_TICK;
  }

  public void leaveGame() {
    if (matchmaking_client != null) {
      if (getFreeQuitTicksLeft(local_player.getWorld()) >= 0) {
        matchmaking_client.notifyGameQuit(local_player.getPlayerInfo().name());
      } else {
        matchmaking_client.notifyGameLost();
      }
    }
  }

  public void gameWon() {
    if (matchmaking_client != null) {
      matchmaking_client.notifyGameWon();
    }
  }

  boolean isWaitingForAck() {
    return matchmaking_client != null && matchmaking_client.isWaitingForGameWonAck();
  }
}
