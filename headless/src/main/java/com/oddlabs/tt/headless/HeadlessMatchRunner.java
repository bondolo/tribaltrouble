package com.oddlabs.tt.headless;

import com.oddlabs.tt.net.HeadlessMultiplayerHarness;
import com.oddlabs.tt.net.HeadlessSimulationInstance;
import com.oddlabs.tt.net.PeerHub;
import com.oddlabs.tt.procedural.landscape.IslandGenerator;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.WorldMerkleTree;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import com.oddlabs.tt.simulation.player.UnitInfo;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/// Orchestrator that provisions procedural islands, initializes peer instances, and runs simulation matches to victory.
public final class HeadlessMatchRunner {
  private static final Logger logger = Logger.getLogger(HeadlessMatchRunner.class.getName());
  private final SimulationData simulationData;

  public HeadlessMatchRunner() throws IOException {
    this(SimulationData.load());
  }

  public HeadlessMatchRunner(SimulationData simulationData) {
    this.simulationData = simulationData;
  }

  /// Executes a headless match until one team remains alive or `config.maxTicks()` is reached.
  public HeadlessMatchResult run(HeadlessMatchConfig config)
      throws TimeoutException, InterruptedException, IOException {
    int numPlayers = config.players().size();
    List<PlayerSlot> playerSlots = new ArrayList<>(numPlayers);
    List<UnitInfo> unitInfos = new ArrayList<>(numPlayers);

    for (int i = 0; i < numPlayers; i++) {
      HeadlessMatchConfig.PlayerConfig playerConfig = config.players().get(i);
      PlayerSlot slot = new PlayerSlot(i);
      slot.setType(SlotType.AI);
      slot.setAIDifficulty(playerConfig.aiDifficulty());
      slot.setReady(true);
      slot.setInfo(new PlayerInfo(playerConfig.team(), playerConfig.tribe(), playerConfig.name()));
      slot.setNetworkPeer(true);
      playerSlots.add(slot);
      unitInfos.add(playerConfig.unitInfo());
    }

    BuildingFootprints footprints = simulationData.tribeData().buildingFootprints();
    IslandGenerator generator = new IslandGenerator(config.islandConfig(), footprints);
    Landscape landscape = generator.generate(numPlayers, config.worldParameters().initialUnitCount(), 0.0f);

    try (HeadlessMultiplayerHarness harness =
        HeadlessMultiplayerHarness.create(
            landscape,
            config.worldParameters(),
            playerSlots,
            unitInfos,
            config.timeManager(),
            PeerHub.DEFAULT_TICKS_PER_CHECKSUM,
            simulationData)) {

      for (HeadlessSimulationInstance instance : harness.getInstances()) {
        for (Player player : instance.getWorld().getPlayers()) {
          player.setCommandRejectedListener((action, entityId, reason) ->
              logger.log(
                  Level.FINE,
                  "Command rejected on player {0} for {1} (entity {2}): {3}",
                  new Object[] {player.getPlayerInfo().name(), action, entityId, reason}));
        }
      }

      harness.awaitSynchronized(Duration.ofSeconds(10));
      harness.verifyChecksums();

      int initialTick = harness.getInstances().getFirst().getTick();
      int maxTicks = config.maxTicks();
      int checksumInterval = config.checksumIntervalTicks();
      final int progressIntervalTicks = 5_000;
      long lastProgressTimeNanos = System.nanoTime();
      int lastProgressTick = initialTick;
      long lastTickAdvanceNanos = System.nanoTime();
      int lastObservedTick = initialTick;
      Duration stallTimeout = config.stallTimeout();
      long stallTimeoutNanos = Math.max(0L, stallTimeout.toNanos());

      while (true) {
        harness.stepConcurrent();
        int minTick =
            harness.getInstances().stream().mapToInt(HeadlessSimulationInstance::getTick).min().orElse(initialTick);

        if (minTick != lastObservedTick) {
          lastObservedTick = minTick;
          lastTickAdvanceNanos = System.nanoTime();
        } else if (stallTimeoutNanos > 0L && System.nanoTime() - lastTickAdvanceNanos > stallTimeoutNanos) {
          List<String> instanceState =
              harness.getInstances().stream()
                  .map(i ->
                      i.getLocalPlayer().getPlayerInfo().name() + "@" + i.getTick() + "(alive=" + i.isAlive() + ")")
                  .toList();
          throw new TimeoutException(
              "Simulation stalled: tick " + minTick + " has not advanced for " + stallTimeout + ": " + instanceState);
        }

        if (!harness.areTicksAligned()) {
          continue;
        }
        int currentTick = harness.getInstances().getFirst().getTick();
        int elapsedTicks = currentTick - initialTick;

        if (checksumInterval > 0 && currentTick % checksumInterval == 0) {
          harness.verifyChecksums();
        }

        if (elapsedTicks > 0 && elapsedTicks % progressIntervalTicks == 0) {
          long nowNanos = System.nanoTime();
          double seconds = (nowNanos - lastProgressTimeNanos) / 1_000_000_000.0;
          double ticksPerSec = seconds > 0.0 ? (currentTick - lastProgressTick) / seconds : 0.0;
          lastProgressTimeNanos = nowNanos;
          lastProgressTick = currentTick;

          if (logger.isLoggable(Level.INFO)) {
            StringBuilder progress = new StringBuilder();
            progress.append(
                String.format("Tick %d (+%d/%d, %.1f ticks/s):", currentTick, elapsedTicks, maxTicks, ticksPerSec));
            for (HeadlessSimulationInstance instance : harness.getInstances()) {
              Player player = instance.getLocalPlayer();
              int units = player.getUnitCountContainer().getNumSupplies();
              int buildings = player.getBuildingCountContainer().getNumSupplies();
              boolean hasChief = player.hasActiveChieftain();
              int magics = player.getMagics();
              progress.append(
                  String.format(
                      " [%s(T%d): %d units, %d bldgs, chief=%b, magics=%d, alive=%b]",
                      player.getPlayerInfo().name(),
                      player.getPlayerInfo().team(),
                      units,
                      buildings,
                      hasChief,
                      magics,
                      instance.isAlive()));
            }
            logger.info(progress.toString());
          }
        }

        int firstAliveTeam = 0;
        boolean hasFirstTeam = false;
        boolean multipleTeamsAlive = false;
        boolean anyNonNeutralAlive = false;
        for (HeadlessSimulationInstance instance : harness.getInstances()) {
          if (instance.isAlive()) {
            int team = instance.getLocalPlayer().getPlayerInfo().team();
            if (team != PlayerInfo.TEAM_NEUTRAL) {
              anyNonNeutralAlive = true;
              if (!hasFirstTeam) {
                firstAliveTeam = team;
                hasFirstTeam = true;
              } else if (firstAliveTeam != team) {
                multipleTeamsAlive = true;
                break;
              }
            }
          }
        }

        if (!multipleTeamsAlive && hasFirstTeam) {
          harness.verifyChecksums();
          int winningTeam = firstAliveTeam;
          int totalMagicCasts =
              harness.getInstances().getFirst().getWorld().getPlayers().stream().mapToInt(Player::getMagics).sum();
          logger.info(() ->
              "Victory achieved by team "
                  + winningTeam
                  + " at tick "
                  + currentTick
                  + " (magic casts: "
                  + totalMagicCasts
                  + ")");
          return createMatchResult(harness, winningTeam, true, currentTick, totalMagicCasts);
        }

        if (!anyNonNeutralAlive) {
          harness.verifyChecksums();
          int totalMagicCasts =
              harness.getInstances().getFirst().getWorld().getPlayers().stream().mapToInt(Player::getMagics).sum();
          logger.info(() -> "All teams eliminated at tick " + currentTick + " (magic casts: " + totalMagicCasts + ")");
          return createMatchResult(harness, -1, false, currentTick, totalMagicCasts);
        }

        if (elapsedTicks >= maxTicks) {
          harness.verifyChecksums();
          int totalMagicCasts =
              harness.getInstances().getFirst().getWorld().getPlayers().stream().mapToInt(Player::getMagics).sum();
          logger.info(() ->
              "Match reached maximum tick limit "
                  + maxTicks
                  + " (elapsed ticks: "
                  + elapsedTicks
                  + ", magic casts: "
                  + totalMagicCasts
                  + ")");
          return createMatchResult(harness, -1, false, currentTick, totalMagicCasts);
        }
      }
    }
  }

  private static HeadlessMatchResult createMatchResult(
      HeadlessMultiplayerHarness harness, int winningTeam, boolean victory, int currentTick, int totalMagicCasts) {
    List<Integer> survivingPlayers = new ArrayList<>();
    for (HeadlessSimulationInstance instance : harness.getInstances()) {
      if (instance.isAlive()) {
        survivingPlayers.add(instance.getPlayerIndex());
      }
    }
    HeadlessSimulationInstance reference = harness.getInstances().getFirst();
    long merkleRootHash = WorldMerkleTree.capture(reference.getWorld()).rootHash();
    return new HeadlessMatchResult(
        winningTeam, victory, currentTick, reference.getChecksum(), merkleRootHash, survivingPlayers, totalMagicCasts);
  }
}
