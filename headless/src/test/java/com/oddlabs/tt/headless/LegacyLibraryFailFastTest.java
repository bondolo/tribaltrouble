package com.oddlabs.tt.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.headless.LegacyLibraryValidationSimulationTest.LegacyRunRecord;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.player.UnitInfo;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

/// Verifies fail-fast failure limits and cooperative match cancellation for legacy validation runs.
@NullMarked
final class LegacyLibraryFailFastTest {

  private static LegacyRunRecord sampleRecord(int runId) {
    return new LegacyRunRecord(
        runId + 2, runId, 42, 256, Terrain.NATIVE, 0.5f, 0.5f, 0.5f, 1000, "0:NATIVE:NORMAL", 0, 100, 123, 0x1L);
  }

  private static HeadlessMatchResult failingResult() {
    return new HeadlessMatchResult(1, true, 100, 123, 0x1L, List.of(1));
  }

  @Test
  void parseMaxFailuresUsesDefaultAndAllowsOverrides() {
    assertEquals(
        LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
        LegacyLibraryValidationSimulationTest.parseMaxFailures(null));
    assertEquals(
        LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
        LegacyLibraryValidationSimulationTest.parseMaxFailures(""));
    assertEquals(
        LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
        LegacyLibraryValidationSimulationTest.parseMaxFailures("   "));
    assertEquals(3, LegacyLibraryValidationSimulationTest.parseMaxFailures(" 3 "));
    assertEquals(0, LegacyLibraryValidationSimulationTest.parseMaxFailures("0"));
    assertEquals(-1, LegacyLibraryValidationSimulationTest.parseMaxFailures("-1"));
    assertThrows(NumberFormatException.class, () -> LegacyLibraryValidationSimulationTest.parseMaxFailures("abc"));
  }

  @Test
  void abortsSubsequentRunsAfterMaxFailuresReached() {
    AtomicInteger failureCount = new AtomicInteger();
    AtomicInteger invocations = new AtomicInteger();

    for (int i = 0; i < 15; i++) {
      LegacyRunRecord record = sampleRecord(i);
      if (i < LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES) {
        assertThrows(
            AssertionError.class,
            () ->
                LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                    failureCount,
                    LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
                    record,
                    _ -> {
                      invocations.incrementAndGet();
                      return Optional.of(failingResult());
                    }));
      } else {
        assertThrows(
            TestAbortedException.class,
            () ->
                LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                    failureCount,
                    LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
                    record,
                    _ -> {
                      invocations.incrementAndGet();
                      return Optional.of(failingResult());
                    }));
      }
    }

    assertEquals(LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES, failureCount.get());
    assertEquals(LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES, invocations.get());
  }

  @Test
  void abortsWhenInFlightRunnerCancels() {
    AtomicInteger failureCount = new AtomicInteger(0);
    LegacyRunRecord record = sampleRecord(0);

    assertThrows(
        TestAbortedException.class,
        () ->
            LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                failureCount,
                LegacyLibraryValidationSimulationTest.DEFAULT_MAX_FAILURES,
                record,
                _ -> Optional.empty()));

    assertEquals(0, failureCount.get());
  }

  @Test
  void nonPositiveMaxFailuresDoesNotStopEarly() {
    AtomicInteger failureCount = new AtomicInteger();
    AtomicInteger invocations = new AtomicInteger();

    for (int i = 0; i < 12; i++) {
      LegacyRunRecord record = sampleRecord(i);
      assertThrows(
          AssertionError.class,
          () ->
              LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                  failureCount,
                  0,
                  record,
                  _ -> {
                    invocations.incrementAndGet();
                    return Optional.of(failingResult());
                  }));
    }

    assertEquals(12, failureCount.get());
    assertEquals(12, invocations.get());
  }

  @Test
  void runnerRuntimeExceptionsCountTowardFailureLimit() {
    AtomicInteger failureCount = new AtomicInteger();
    AtomicInteger invocations = new AtomicInteger();

    for (int i = 0; i < 3; i++) {
      LegacyRunRecord record = sampleRecord(i);
      if (i < 2) {
        assertThrows(
            IllegalStateException.class,
            () ->
                LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                    failureCount,
                    2,
                    record,
                    _ -> {
                      invocations.incrementAndGet();
                      throw new IllegalStateException("boom");
                    }));
      } else {
        assertThrows(
            TestAbortedException.class,
            () ->
                LegacyLibraryValidationSimulationTest.executeWithFailureLimit(
                    failureCount,
                    2,
                    record,
                    _ -> {
                      invocations.incrementAndGet();
                      throw new IllegalStateException("boom");
                    }));
      }
    }

    assertEquals(2, failureCount.get());
    assertEquals(2, invocations.get());
  }

  @Test
  void runCancellableStopsPromptlyWhenCancelled() throws IOException {
    IslandConfig island = new IslandConfig(Terrain.NATIVE, 256, 0.5f, 0.5f, 0.5f, 42);
    var rules = SimulationData.load().rules();
    WorldParameters params = WorldParameters.withDefaults("42", rules);
    UnitInfo units = new UnitInfo(false, false, 0, false, rules.player().initialUnitCount(), 0, 0, 0);
    HeadlessMatchConfig config =
        new HeadlessMatchConfig(
            island,
            params,
            List.of(
                new HeadlessMatchConfig.PlayerConfig(0, Tribe.NATIVES, AIDifficulty.NORMAL, "P0", units),
                new HeadlessMatchConfig.PlayerConfig(1, Tribe.VIKINGS, AIDifficulty.NORMAL, "P1", units)),
            1_000,
            50);
    LegacyValidationMatchRunner runner = new LegacyValidationMatchRunner();

    assertTrue(runner.runCancellable(config, () -> true).isEmpty());

    AtomicInteger checks = new AtomicInteger();
    Optional<HeadlessMatchResult> midRunCancelled = runner.runCancellable(config, () -> checks.incrementAndGet() >= 2);
    assertTrue(midRunCancelled.isEmpty());
    assertEquals(2, checks.get());
  }

  @Test
  void formatPosHashIncludesZeroPaddedSeedAndCallCount() {
    assertEquals(
        "MODERN POSHASH t=42 hash=-12345 cs=99 rngCalls=777 rngSeed=000000000abc",
        LegacyValidationMatchRunner.formatPosHash(42, -12345L, 99, 777L, 0xABCL));
    assertEquals(
        "MODERN POSHASH t=0 hash=0 cs=0 rngCalls=0 rngSeed=000000000000",
        LegacyValidationMatchRunner.formatPosHash(0, 0L, 0, 0L, 0L));
    assertEquals(
        "MODERN POSHASH t=1 hash=1 cs=1 rngCalls=1 rngSeed=ffffffffffff",
        LegacyValidationMatchRunner.formatPosHash(1, 1L, 1, 1L, 0xFFFF_FFFF_FFFFL));
  }
}
