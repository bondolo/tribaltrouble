package com.oddlabs.tt.headless;

import com.oddlabs.tt.ai.AI;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.util.IntRangeFilter;
import com.oddlabs.tt.procedural.landscape.IslandGenerator;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.NotificationListener;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.WorldMerkleTree;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Runs a single-world, deterministic validation match matching legacy game execution.
@NullMarked
public final class LegacyValidationMatchRunner {
  private static final Logger logger = Logger.getLogger(LegacyValidationMatchRunner.class.getSimpleName());
  private static final int CANCEL_CHECK_MASK = 0xFF;

  private final SimulationData simulationData;

  public LegacyValidationMatchRunner() throws IOException {
    this(SimulationData.load());
  }

  public LegacyValidationMatchRunner(SimulationData simulationData) {
    this.simulationData = simulationData;
  }

  SimulationData getSimulationData() {
    return simulationData;
  }

  public HeadlessMatchResult run(HeadlessMatchConfig config) {
    return runCancellable(config, () -> false).orElseThrow();
  }

  public Optional<HeadlessMatchResult> runCancellable(HeadlessMatchConfig config, BooleanSupplier shouldCancel) {
    if (shouldCancel.getAsBoolean()) {
      return Optional.empty();
    }
    BuildingFootprints footprints = simulationData.tribeData().buildingFootprints();
    IslandGenerator generator = new IslandGenerator(config.islandConfig(), footprints);
    Landscape landscape = generator.generate(config.players().size(), config.worldParameters().initialUnitCount(), 0f);

    int numMatchPlayers = config.players().size();
    List<PlayerConfig> playerConfigs = new ArrayList<>(numMatchPlayers);
    for (int i = 0; i < numMatchPlayers; i++) {
      var p = config.players().get(i);
      var info = new PlayerInfo(p.team(), p.tribe(), p.name());
      playerConfigs.add(new PlayerConfig(info));
    }

    World world =
        new World(
            config.worldParameters(),
            landscape,
            playerConfigs,
            NotificationListener.EMPTY,
            GameSpeed.NORMAL,
            simulationData);

    for (int i = 0; i < numMatchPlayers; i++) {
      var pConfig = config.players().get(i);
      Player player = world.getPlayers().get(i);

      AI ai = AI.create(player, pConfig.aiDifficulty());
      if (ai != null) {
        world.addTickListener(ai::tick);
      }

      player.initializeStartingArmy(landscape.startingLocations().get(i), pConfig.unitInfo(), GameSpeed.NORMAL, null);
    }

    for (Player p : world.getPlayers()) {
      p.setCommandRejectedListener((action, entityId, reason) ->
          logger.log(
              Level.FINE,
              "Command rejected on player {0} for {1} (entity {2}): {3}",
              new Object[] {p.getPlayerInfo().name(), action, entityId, reason}));
    }

    int maxTicks = config.maxTicks();
    List<Player> players = world.getPlayers();
    int numPlayers = players.size();

    @Nullable IntRangeFilter dumpTicksFilter = IntRangeFilter.parseOrNull(System.getProperty("dumpTicks"));
    String dumpIntervalStr = System.getProperty("dumpInterval");
    int dumpInterval = dumpIntervalStr != null ? Integer.parseInt(dumpIntervalStr) : 0;

    for (int currentTick = 1; currentTick <= maxTicks; currentTick++) {
      if ((currentTick & CANCEL_CHECK_MASK) == 0 && shouldCancel.getAsBoolean()) {
        return Optional.empty();
      }
      world.tick();
      boolean matchDumpTick = dumpTicksFilter != null && dumpTicksFilter.matches(currentTick);
      if ((dumpInterval > 0 && currentTick % dumpInterval == 0) || matchDumpTick) {
        long hash = 0;
        for (Player p : world.getPlayers()) {
          for (com.oddlabs.tt.simulation.model.Selectable<?> s : p.getUnits().getSet()) {
            hash = 31 * hash + Float.floatToIntBits(s.getPositionX());
            hash = 31 * hash + Float.floatToIntBits(s.getPositionY());
          }
        }
        IO.println(
            formatPosHash(currentTick, hash, world.getChecksum(), world.getRandomCallCount(), world.getRandomSeed()));
      }
      if (matchDumpTick) {
        IO.println(String.format(Locale.ROOT, "MODERN TICK %d: checksum=%d", currentTick, world.getChecksum()));
        int idx = 0;
        for (Player p : world.getPlayers()) {
          for (com.oddlabs.tt.simulation.model.Selectable<?> s : p.getUnits().getSet()) {
            IO.println(
                String.format(
                    Locale.ROOT,
                    "MODERN UNIT t=%d i=%d p=%s pos=(%.6f,%.6f) grid=(%d,%d) act=%s",
                    currentTick,
                    idx++,
                    p.getPlayerInfo().name(),
                    s.getPositionX(),
                    s.getPositionY(),
                    s.getGridX(),
                    s.getGridY(),
                    s.getActivity()));
          }
        }
      }

      int firstAliveTeam = 0;
      boolean hasFirstTeam = false;
      boolean multipleTeamsAlive = false;
      boolean anyPlayerAlive = false;

      for (int i = 0; i < numPlayers; i++) {
        Player player = players.get(i);
        if (player.isAlive()) {
          anyPlayerAlive = true;
          int team = player.getPlayerInfo().team();
          if (!hasFirstTeam) {
            firstAliveTeam = team;
            hasFirstTeam = true;
          } else if (firstAliveTeam != team) {
            multipleTeamsAlive = true;
            break;
          }
        }
      }

      int tick = currentTick;
      if (!multipleTeamsAlive && hasFirstTeam) {
        int winningTeam = firstAliveTeam;
        logger.info(() -> "Legacy validation victory achieved by team " + winningTeam + " at tick " + tick);
        List<Integer> survivingPlayers = new ArrayList<>(numPlayers);
        for (int i = 0; i < numPlayers; i++) {
          if (players.get(i).isAlive()) {
            survivingPlayers.add(i);
          }
        }
        return Optional.of(
            new HeadlessMatchResult(
                winningTeam,
                true,
                world.getTick(),
                world.getChecksum(),
                WorldMerkleTree.capture(world).rootHash(),
                survivingPlayers));
      }

      if (!anyPlayerAlive) {
        logger.info(() -> "All teams eliminated at tick " + tick);
        return Optional.of(
            new HeadlessMatchResult(
                -1, false, world.getTick(), world.getChecksum(), WorldMerkleTree.capture(world).rootHash(), List.of()));
      }
    }

    logger.info(() -> "Match reached maximum tick limit " + maxTicks);
    List<Integer> survivingPlayers = new ArrayList<>(numPlayers);
    for (int i = 0; i < numPlayers; i++) {
      if (players.get(i).isAlive()) {
        survivingPlayers.add(i);
      }
    }
    return Optional.of(
        new HeadlessMatchResult(
            -1,
            false,
            world.getTick(),
            world.getChecksum(),
            WorldMerkleTree.capture(world).rootHash(),
            survivingPlayers));
  }

  static String formatPosHash(int tick, long posHash, int checksum, long rngCalls, long rngSeed) {
    return String.format(
        Locale.ROOT,
        "MODERN POSHASH t=%d hash=%d cs=%d rngCalls=%d rngSeed=%012x",
        tick,
        posHash,
        checksum,
        rngCalls,
        rngSeed);
  }
}
