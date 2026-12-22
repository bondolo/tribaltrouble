package com.oddlabs.tt.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.IntRangeFilter;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.player.UnitInfo;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.opentest4j.TestAbortedException;

/// Validates simulation execution parity against the legacy simulation baseline library.
@NullMarked
@Tag("integration")
@Tag("release")
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class LegacyLibraryValidationSimulationTest {
  static final int DEFAULT_MAX_FAILURES = 10;

  private final AtomicInteger failureCount = new AtomicInteger(0);
  private final SimulationData simulationData;
  private final int maxFailures =
      parseMaxFailures(System.getProperty("maxFailures", System.getProperty("test.maxFailures")));

  LegacyLibraryValidationSimulationTest() throws IOException {
    this.simulationData = SimulationData.load();
  }

  record LegacyRunRecord(
      int lineNumber,
      int runId,
      int seed,
      int metersPerWorld,
      Terrain terrain,
      float hills,
      float vegetation,
      float supplies,
      int maxTicks,
      String playersStr,
      int expectedWinningTeam,
      int expectedFinishTick,
      int expectedWorldChecksum,
      long expectedMerkleRootHash) {
    @Override
    public String toString() {
      return "Line " + lineNumber + ": Run " + runId + " (seed=" + seed + ", " + terrain + ", " + metersPerWorld + "m)";
    }
  }

  static Stream<LegacyRunRecord> provideLegacyRuns() throws IOException {
    List<LegacyRunRecord> records = loadLibrary();
    String linesProp = System.getProperty("lines", System.getProperty("test.lines"));
    String runsProp = System.getProperty("runs", System.getProperty("test.runs"));

    IntRangeFilter linesFilter = IntRangeFilter.parseOrMatchAll(linesProp);
    IntRangeFilter runsFilter = IntRangeFilter.parseOrMatchAll(runsProp);

    return records.stream().filter(r -> linesFilter.matches(r.lineNumber())).filter(r -> runsFilter.matches(r.runId()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("provideLegacyRuns")
  @Execution(ExecutionMode.CONCURRENT)
  void validateLegacyRun(LegacyRunRecord record) {
    executeWithFailureLimit(
        failureCount,
        maxFailures,
        record,
        cancelled ->
            new LegacyValidationMatchRunner(simulationData)
                .runCancellable(toMatchConfig(record, simulationData), cancelled));
  }

  static int parseMaxFailures(@Nullable String raw) {
    if (raw == null || raw.isBlank()) {
      return DEFAULT_MAX_FAILURES;
    }
    return Integer.parseInt(raw.trim());
  }

  static void executeWithFailureLimit(
      AtomicInteger failureCount,
      int maxFailures,
      LegacyRunRecord record,
      Function<BooleanSupplier, Optional<HeadlessMatchResult>> runner) {
    BooleanSupplier limitReached = () -> maxFailures > 0 && failureCount.get() >= maxFailures;
    Assumptions.assumeTrue(!limitReached.getAsBoolean(), () -> "Skipped after reaching " + maxFailures + " failures");
    try {
      Optional<HeadlessMatchResult> result = runner.apply(limitReached);
      if (result.isEmpty()) {
        Assumptions.abort("Aborted in-flight run after reaching " + maxFailures + " failures");
      }
      assertResult(record, result.orElseThrow());
    } catch (TestAbortedException e) {
      throw e;
    } catch (AssertionError | RuntimeException e) {
      failureCount.incrementAndGet();
      throw e;
    }
  }

  static void runAndAssert(LegacyValidationMatchRunner runner, LegacyRunRecord record) {
    assertResult(record, runner.run(toMatchConfig(record, runner.getSimulationData())));
  }

  static void assertResult(LegacyRunRecord record, HeadlessMatchResult result) {
    assertEquals(
        record.expectedWinningTeam(), result.winningTeam(), "Run " + record.runId() + " winning team mismatch");
    assertEquals(record.expectedFinishTick(), result.finalTick(), "Run " + record.runId() + " finish tick mismatch");
    assertEquals(
        record.expectedWorldChecksum(), result.finalChecksum(), "Run " + record.runId() + " final checksum mismatch");
    assertEquals(
        formatMerkleRootHash(record.expectedMerkleRootHash()),
        formatMerkleRootHash(result.finalMerkleRootHash()),
        "Run " + record.runId() + " final Merkle root hash mismatch");
  }

  static long parseMerkleRootHash(String raw) {
    String hex = raw.startsWith("0x") || raw.startsWith("0X") ? raw.substring(2) : raw;
    return Long.parseUnsignedLong(hex, 16);
  }

  static String formatMerkleRootHash(long hash) {
    return String.format(Locale.ROOT, "0x%016x", hash);
  }

  static HeadlessMatchConfig toMatchConfig(LegacyRunRecord record, SimulationData simulationData) {
    IslandConfig islandConfig =
        new IslandConfig(
            record.terrain(),
            record.metersPerWorld(),
            record.hills(),
            record.vegetation(),
            record.supplies(),
            record.seed());

    var rules = simulationData.rules();
    WorldParameters worldParameters = WorldParameters.withDefaults("MAP", rules);

    String[] playerTokens = record.playersStr().split(";");
    List<HeadlessMatchConfig.PlayerConfig> players = new ArrayList<>();
    UnitInfo unitInfo = new UnitInfo(false, false, 0, false, rules.player().initialUnitCount(), 0, 0, 0);

    for (int i = 0; i < playerTokens.length; i++) {
      String[] parts = playerTokens[i].split(":");
      int team = Integer.parseInt(parts[0]);
      Tribe tribe = "VIKING".equalsIgnoreCase(parts[1]) ? Tribe.VIKINGS : Tribe.NATIVES;
      AIDifficulty aiDifficulty =
          switch (parts[2].toUpperCase()) {
            case "EASY" -> AIDifficulty.EASY;
            case "HARD" -> AIDifficulty.HARD;
            default -> AIDifficulty.NORMAL;
          };

      players.add(new HeadlessMatchConfig.PlayerConfig(team, tribe, aiDifficulty, "AI-" + i, unitInfo));
    }

    return new HeadlessMatchConfig(islandConfig, worldParameters, players, record.maxTicks(), 50);
  }

  static List<LegacyRunRecord> loadLibrary() throws IOException {
    List<LegacyRunRecord> list = new ArrayList<>();
    try (InputStream in =
        LegacyLibraryValidationSimulationTest.class.getResourceAsStream("/legacy_validation_library.csv")) {
      Objects.requireNonNull(in, "legacy_validation_library.csv not found in test resources");
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
        int lineNumber = 1; // line 1 is header
        reader.readLine(); // skip header
        String line;
        while ((line = reader.readLine()) != null) {
          lineNumber++;
          line = line.trim();
          if (line.isEmpty() || line.startsWith("#")) {
            continue;
          }
          String[] cols = line.split(",");
          list.add(
              new LegacyRunRecord(
                  lineNumber,
                  Integer.parseInt(cols[0]),
                  Integer.parseInt(cols[1]),
                  Integer.parseInt(cols[2]),
                  Terrain.valueOf(cols[3].toUpperCase()),
                  Float.parseFloat(cols[4]),
                  Float.parseFloat(cols[5]),
                  Float.parseFloat(cols[6]),
                  Integer.parseInt(cols[7]),
                  cols[8],
                  Integer.parseInt(cols[9]),
                  Integer.parseInt(cols[10]),
                  Integer.parseInt(cols[11]),
                  parseMerkleRootHash(cols[12])));
        }
      }
    }
    return list;
  }
}
