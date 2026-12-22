package com.oddlabs.tt.headless;

import com.oddlabs.net.TickTimeManager;
import com.oddlabs.tt.base.map.MapCode;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.SimulationRules;
import com.oddlabs.tt.simulation.player.UnitInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/// Standalone executable entry point for running headless match sessions.
public final class Main {
  private static final int SLIDER_MAX_VALUE = 10;

  private Main() {}

  /// Decodes an encoded map code into a [HeadlessMatchConfig].
  public static HeadlessMatchConfig parseMapKey(String mapCode, int maxTicks, SimulationRules rules) {
    var params = MapCode.decode(mapCode);

    Terrain terrain = params.terrainType();
    int metersPerWorld = params.size().metersPerWorld() * HeightMap.METERS_PER_UNIT_GRID;
    float hills = params.hills() / (float) SLIDER_MAX_VALUE;
    float vegetation = params.vegetation() / (float) SLIDER_MAX_VALUE;
    float supplies = params.supplies() / (float) SLIDER_MAX_VALUE;

    IslandConfig islandConfig = new IslandConfig(terrain, metersPerWorld, hills, vegetation, supplies, params.seed());
    WorldParameters worldParameters = WorldParameters.withDefaults("mapkey_" + mapCode, rules);
    UnitInfo defaultUnits = new UnitInfo(true, true, 0, false, rules.player().initialUnitCount(), 0, 0, 0);

    List<HeadlessMatchConfig.PlayerConfig> players = new ArrayList<>();
    Tribe tribe0 = params.player0Tribe();
    players.add(
        new HeadlessMatchConfig.PlayerConfig(
            params.player0Team(), tribe0, AIDifficulty.NORMAL, "Player-0", defaultUnits));

    for (int i = 0; i < params.otherSlots().size(); i++) {
      var setting = params.otherSlots().get(i);
      if (setting.difficulty() == AIDifficulty.NONE) {
        continue;
      }
      int playerIndex = i + 1;
      players.add(
          new HeadlessMatchConfig.PlayerConfig(
              setting.team(), setting.tribe(), setting.difficulty(), "Bot-" + playerIndex, defaultUnits));
    }

    return new HeadlessMatchConfig(
        islandConfig, worldParameters, players, maxTicks, HeadlessMatchConfig.DEFAULT_CHECKSUM_INTERVAL);
  }

  static void main(String[] args) throws Exception {
    int seed = new Random().nextInt();
    int maxTicks = HeadlessMatchConfig.DEFAULT_MAX_TICKS;
    Terrain terrain = Terrain.NATIVE;
    AIDifficulty difficulty = AIDifficulty.NORMAL;
    String mapKey = null;
    Duration stallTimeout = HeadlessMatchConfig.DEFAULT_STALL_TIMEOUT;

    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--map-key", "--map-code", "-m" -> {
          if (i + 1 < args.length) {
            mapKey = args[++i];
          }
        }
        case "--seed", "-s" -> {
          if (i + 1 < args.length) {
            seed = Integer.parseInt(args[++i]);
          }
        }
        case "--max-ticks", "-t" -> {
          if (i + 1 < args.length) {
            maxTicks = Integer.parseInt(args[++i]);
          }
        }
        case "--stall-timeout" -> {
          if (i + 1 < args.length) {
            long seconds = Long.parseLong(args[++i]);
            stallTimeout = seconds > 0 ? Duration.ofSeconds(seconds) : Duration.ZERO;
          }
        }
        case "--terrain" -> {
          if (i + 1 < args.length) {
            terrain = Terrain.valueOf(args[++i].toUpperCase());
          }
        }
        case "--difficulty", "-d" -> {
          if (i + 1 < args.length) {
            difficulty =
                switch (args[++i].toLowerCase()) {
                  case "easy" -> AIDifficulty.EASY;
                  case "hard" -> AIDifficulty.HARD;
                  default -> AIDifficulty.NORMAL;
                };
          }
        }
        default -> {}
      }
    }

    SimulationData simulationData = SimulationData.load();
    SimulationRules rules = simulationData.rules();
    HeadlessMatchConfig config;
    if (mapKey != null) {
      HeadlessMatchConfig parsed = parseMapKey(mapKey, maxTicks, rules);
      config =
          new HeadlessMatchConfig(
              parsed.islandConfig(),
              parsed.worldParameters(),
              parsed.players(),
              parsed.maxTicks(),
              parsed.checksumIntervalTicks(),
              parsed.timeManager(),
              stallTimeout);
    } else {
      IslandConfig islandConfig =
          new IslandConfig(terrain, 256 * HeightMap.METERS_PER_UNIT_GRID, 0.5f, 0.5f, 0.5f, seed);

      WorldParameters worldParameters = WorldParameters.withDefaults("headless_seed_" + seed, rules);

      UnitInfo defaultUnits = new UnitInfo(false, false, 0, false, rules.player().initialUnitCount(), 0, 0, 0);

      List<HeadlessMatchConfig.PlayerConfig> players =
          List.of(
              new HeadlessMatchConfig.PlayerConfig(0, Tribe.VIKINGS, difficulty, "Bot-Vikings", defaultUnits),
              new HeadlessMatchConfig.PlayerConfig(1, Tribe.NATIVES, difficulty, "Bot-Natives", defaultUnits));

      config =
          new HeadlessMatchConfig(
              islandConfig,
              worldParameters,
              players,
              maxTicks,
              HeadlessMatchConfig.DEFAULT_CHECKSUM_INTERVAL,
              new TickTimeManager(),
              stallTimeout);
    }

    HeadlessMatchRunner runner = new HeadlessMatchRunner(simulationData);
    HeadlessMatchResult result = runner.run(config);

    IO.println("Match concluded:");
    IO.println("  Victory: " + result.victory());
    IO.println("  Winning Team: " + result.winningTeam());
    IO.println("  Final Tick: " + result.finalTick());
    IO.println("  Checksum: " + result.finalChecksum());
    IO.println(String.format(Locale.ROOT, "  Merkle Root: 0x%016x", result.finalMerkleRootHash()));
    IO.println("  Surviving Players: " + result.survivingPlayerIndices());
  }
}
