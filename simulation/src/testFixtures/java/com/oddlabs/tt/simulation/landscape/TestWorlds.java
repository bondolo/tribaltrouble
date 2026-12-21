package com.oddlabs.tt.simulation.landscape;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/// Test factory creating clean single-player and multi-player {@link World} instances with default settings.
@NullMarked
public final class TestWorlds {
  private static final WorldParameters DEFAULT_PARAMS = new WorldParameters("1", 5, 20);
  private static final List<PlayerInfo> SINGLE_PLAYER = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
  private static final List<PlayerInfo> TWO_PLAYERS =
      List.of(new PlayerInfo(0, Tribe.VIKINGS, "VikingPlayer"), new PlayerInfo(1, Tribe.NATIVES, "NativePlayer"));

  private TestWorlds() {}

  public static SimulationData loadSimulationData() {
    try {
      return SimulationData.load();
    } catch (IOException e) {
      throw new AssertionError("Failed to load packaged SimulationData in test fixture", e);
    }
  }

  public static World flatSinglePlayer(int gridSize) {
    return singlePlayer(FlatLandscape.create(gridSize));
  }

  public static World singlePlayer(Landscape landscape) {
    return create(landscape, SINGLE_PLAYER);
  }

  public static World flatTwoPlayer(int gridSize) {
    return twoPlayer(FlatLandscape.create(gridSize));
  }

  public static World flatTwoPlayer(int gridSize, GameSpeed initialGameSpeed) {
    return new World(
        DEFAULT_PARAMS,
        FlatLandscape.create(gridSize),
        PlayerConfig.from(TWO_PLAYERS),
        initialGameSpeed,
        loadSimulationData());
  }

  public static World flatTwoPlayer(int gridSize, NotificationListener listener) {
    return new World(
        DEFAULT_PARAMS, FlatLandscape.create(gridSize), PlayerConfig.from(TWO_PLAYERS), listener, loadSimulationData());
  }

  public static World twoPlayer(Landscape landscape) {
    return create(landscape, TWO_PLAYERS);
  }

  public static World flat(int gridSize, List<PlayerInfo> playerInfos) {
    return create(FlatLandscape.create(gridSize), playerInfos);
  }

  private static World create(Landscape landscape, List<PlayerInfo> playerInfos) {
    return new World(DEFAULT_PARAMS, landscape, PlayerConfig.from(playerInfos), loadSimulationData());
  }
}
