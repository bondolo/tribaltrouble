package com.oddlabs.tt.net;

import com.oddlabs.router.SessionID;
import com.oddlabs.tt.ai.AI;
import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerControllerType;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.UnitInfo;
import com.oddlabs.util.Color;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/// Isolated headless simulation instance managing a local world and peer network endpoint.
public final class HeadlessSimulationInstance implements AutoCloseable {
  public static final Color.Linear[] DEFAULT_PLAYER_COLORS =
      Arrays.stream(
              new Color.Standard[] {
                new Color.Standard(0xFFFFBF00), /* Orange */
                new Color.Standard(0xFF007FFF), /* Royal Blue */
                new Color.Standard(0xFFFF0040), /* Red */
                new Color.Standard(0xFF00FFBF), /* Teal */
                new Color.Standard(0xFFBF00FF), /* Purple */
                new Color.Standard(0xFFBFFF00) /* Lime */
              })
          .map(Color.Linear::new)
          .toArray(Color.Linear[]::new);

  private final int playerIndex;
  private final World world;
  private final Player localPlayer;
  private final Map<Player, AI> ais;
  private final AnimationManager animationManager;
  private final PeerHub peerHub;

  private HeadlessSimulationInstance(
      int playerIndex, World world, Map<Player, AI> ais, AnimationManager animationManager, PeerHub peerHub) {
    this.playerIndex = playerIndex;
    this.world = world;
    this.localPlayer = world.getPlayers().get(playerIndex);
    this.ais = Map.copyOf(ais);
    this.animationManager = animationManager;
    this.peerHub = peerHub;
  }

  /// Creates and initializes a headless simulation instance for the specified player slot.
  public static HeadlessSimulationInstance create(
      int playerIndex,
      WorldParameters worldParams,
      Landscape landscape,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      com.oddlabs.net.NetworkSelector network,
      SessionID sessionId,
      @Nullable String routerAddress,
      int routerPort) {
    return create(
        playerIndex,
        worldParams,
        landscape,
        playerSlots,
        unitInfos,
        network,
        sessionId,
        routerAddress,
        routerPort,
        PeerHub.DEFAULT_TICKS_PER_CHECKSUM);
  }

  /// Creates and initializes a headless simulation instance with an explicit checksum interval.
  public static HeadlessSimulationInstance create(
      int playerIndex,
      WorldParameters worldParams,
      Landscape landscape,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      com.oddlabs.net.NetworkSelector network,
      SessionID sessionId,
      @Nullable String routerAddress,
      int routerPort,
      int ticksPerChecksum) {
    PlayerSlot localSlot = playerSlots.get(playerIndex);
    if (!localSlot.isNetworkPeer()) {
      throw new IllegalArgumentException(
          "Headless simulation instances require a network peer slot (got non-peer slot for player "
              + playerIndex
              + ")");
    }

    List<PlayerInfo> playerInfos = playerSlots.stream().map(PlayerSlot::getInfo).toList();

    List<PlayerConfig> playerConfigs = new java.util.ArrayList<>(playerInfos.size());
    for (int i = 0; i < playerInfos.size(); i++) {
      playerConfigs.add(
          new PlayerConfig(
              playerInfos.get(i),
              DEFAULT_PLAYER_COLORS[i % DEFAULT_PLAYER_COLORS.length],
              null,
              PlayerControllerType.fromSlot(playerSlots.get(i)),
              unitInfos.get(i),
              null));
    }

    World world = new World(worldParams, landscape, playerConfigs);

    Player localPlayer = world.getPlayers().get(playerIndex);
    AnimationManager animManager = new AnimationManager();
    StallHandler stallHandler =
        new StallHandler() {
          @Override
          public void stopStall() {}

          @Override
          public void processStall(int tick) {}

          @Override
          public void peerhubFailed() {}
        };

    PeerHub peerHub =
        new PeerHub(
            animManager,
            true,
            localPlayer,
            playerSlots,
            network,
            null,
            null,
            null,
            null,
            sessionId,
            stallHandler,
            routerAddress,
            routerPort,
            ticksPerChecksum);

    Map<Player, AI> ais = AI.attachToWorld(world, playerSlots, localPlayer);
    return new HeadlessSimulationInstance(playerIndex, world, ais, animManager, peerHub);
  }

  public int getPlayerIndex() {
    return playerIndex;
  }

  public World getWorld() {
    return world;
  }

  public Player getLocalPlayer() {
    return localPlayer;
  }

  public @Nullable AI getAI() {
    return ais.get(localPlayer);
  }

  public Optional<AI> getAI(Player player) {
    return Optional.ofNullable(ais.get(player));
  }

  public PeerHub getPeerHub() {
    return peerHub;
  }

  public AnimationManager getAnimationManager() {
    return animationManager;
  }

  public int getTick() {
    return world.getTick();
  }

  public int getChecksum() {
    return world.getChecksum();
  }

  public boolean isSynchronized() {
    return peerHub.isSynchronized();
  }

  public boolean isAlive() {
    return peerHub.isAlive(localPlayer);
  }

  public void animate(float dt) {
    animationManager.runAnimations(dt);
  }

  @Override
  public void close() {
    peerHub.close();
  }
}
