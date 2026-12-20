package com.oddlabs.tt.simulation.landscape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Parity tests verifying [LegacyTTSimulationRandom] matches [Random] bit-for-bit.
@NullMarked
final class LegacyTTSimulationRandomTest {

  @Test
  void testBitExactParityWithJavaUtilRandom() {
    LegacyTTSimulationRandom simRandom = new LegacyTTSimulationRandom();
    Random refRandom = new Random(42L);

    long initialSeed = simRandom.getSeed();
    for (int i = 0; i < 100; i++) {
      assertEquals(refRandom.nextInt(), simRandom.nextInt());
      assertEquals(refRandom.nextInt(17), simRandom.nextInt(17));
      assertEquals(refRandom.nextLong(), simRandom.nextLong());
      assertEquals(refRandom.nextFloat(), simRandom.nextFloat());
      assertEquals(refRandom.nextDouble(), simRandom.nextDouble());
      assertEquals(refRandom.nextBoolean(), simRandom.nextBoolean());
      assertEquals(refRandom.nextGaussian(), simRandom.nextGaussian());
      assertEquals(refRandom.nextGaussian(1.5, 2.5), simRandom.nextGaussian(1.5, 2.5));
    }
    assertNotEquals(initialSeed, simRandom.getSeed());

    simRandom.setSeed(123456L);
    refRandom.setSeed(123456L);
    for (int i = 0; i < 50; i++) {
      assertEquals(refRandom.nextInt(), simRandom.nextInt());
      assertEquals(refRandom.nextGaussian(), simRandom.nextGaussian());
      assertEquals(refRandom.nextGaussian(1.5, 2.5), simRandom.nextGaussian(1.5, 2.5));
    }
  }

  @Test
  void testGaussianCacheStateTracking() {
    LegacyTTSimulationRandom simRandom = new LegacyTTSimulationRandom();
    assertFalse(simRandom.hasNextNextGaussian());
    assertEquals(0.0, simRandom.getNextNextGaussian());

    simRandom.nextGaussian();
    assertTrue(simRandom.hasNextNextGaussian());
    long seedAfterFirst = simRandom.getSeed();

    simRandom.nextGaussian();
    assertEquals(seedAfterFirst, simRandom.getSeed(), "Consuming cached Gaussian must not advance LCG seed");
    assertFalse(simRandom.hasNextNextGaussian());
    assertEquals(0.0, simRandom.getNextNextGaussian());

    simRandom.nextGaussian();
    assertTrue(simRandom.hasNextNextGaussian());

    simRandom.setSeed(99L);
    assertFalse(simRandom.hasNextNextGaussian());
    assertEquals(0.0, simRandom.getNextNextGaussian());
  }

  @Test
  void testCallCountTracksDrawsAndResetsOnSetSeed() {
    LegacyTTSimulationRandom simRandom = new LegacyTTSimulationRandom();
    assertEquals(0L, simRandom.getCallCount());

    simRandom.nextInt();
    assertEquals(1L, simRandom.getCallCount());

    simRandom.nextFloat();
    assertEquals(2L, simRandom.getCallCount());

    simRandom.nextBoolean();
    assertEquals(3L, simRandom.getCallCount());

    simRandom.nextLong();
    assertEquals(5L, simRandom.getCallCount());

    simRandom.nextDouble();
    assertEquals(7L, simRandom.getCallCount());

    long beforeGaussian = simRandom.getCallCount();
    simRandom.nextGaussian();
    long afterFirstGaussian = simRandom.getCallCount();
    assertTrue(afterFirstGaussian >= beforeGaussian + 4L);

    simRandom.nextGaussian();
    assertEquals(afterFirstGaussian, simRandom.getCallCount(), "Cached Gaussian must not increment call count");

    simRandom.setSeed(123L);
    assertEquals(0L, simRandom.getCallCount());
  }

  @Test
  void testTraceDisabledForNullOrBlankSpec() {
    List<String> lines = new ArrayList<>();
    LegacyTTSimulationRandom nullSpec = new LegacyTTSimulationRandom(() -> 1, null, lines::add);
    LegacyTTSimulationRandom blankSpec = new LegacyTTSimulationRandom(() -> 1, "   ", lines::add);
    nullSpec.nextInt();
    blankSpec.nextInt();
    assertTrue(lines.isEmpty());
  }

  @Test
  void testTraceFiltersTicksAndOmitsRandomFrames() {
    AtomicInteger tick = new AtomicInteger(0);
    List<String> lines = new ArrayList<>();
    LegacyTTSimulationRandom simRandom =
        new LegacyTTSimulationRandom(tick::get, " -2 , 5 , 8-9 , 12..13 , 20- ", lines::add);

    int[] ticks = {1, 2, 3, 5, 7, 8, 9, 10, 12, 13, 19, 20, 25};
    for (int t : ticks) {
      tick.set(t);
      simRandom.nextInt();
    }

    int[] expectedTicks = {1, 2, 5, 8, 9, 12, 13, 20, 25};
    assertEquals(expectedTicks.length, lines.size());
    for (int i = 0; i < expectedTicks.length; i++) {
      String line = lines.get(i);
      assertTrue(line.startsWith("RNG t=" + expectedTicks[i] + " call="), () -> "Unexpected trace line: " + line);
      assertTrue(line.contains(" bits=32 val="), () -> "Missing bits/val in trace line: " + line);
      assertTrue(line.contains(" seed="), () -> "Missing seed in trace line: " + line);
      assertFalse(line.contains("LegacyTTSimulationRandom."), () -> "Trace should skip wrapper frame: " + line);
      assertFalse(line.contains("RngTraceConfig."), () -> "Trace should skip config frame: " + line);
      assertFalse(line.contains("Random."), () -> "Trace should skip java.util.Random frame: " + line);
      assertTrue(line.contains("LegacyTTSimulationRandomTest."), () -> "Trace should include test caller: " + line);
    }

    List<String> upperDotLines = new ArrayList<>();
    LegacyTTSimulationRandom upperDotRandom = new LegacyTTSimulationRandom(tick::get, "..2, 5..", upperDotLines::add);
    tick.set(2);
    upperDotRandom.nextInt();
    tick.set(3);
    upperDotRandom.nextInt();
    tick.set(5);
    upperDotRandom.nextInt();
    assertEquals(2, upperDotLines.size());
    assertTrue(upperDotLines.get(0).startsWith("RNG t=2 call=1 "));
    assertTrue(upperDotLines.get(1).startsWith("RNG t=5 call=3 "));
  }

  @Test
  void testTraceRejectsInvalidSpecs() {
    List<String> lines = new ArrayList<>();
    String[] invalidSpecs = {"abc", "10-5", "10..5", "-", "..", "1-2-3", ",", ", ,"};
    for (String spec : invalidSpecs) {
      assertThrows(
          IllegalArgumentException.class,
          () -> new LegacyTTSimulationRandom(() -> 1, spec, lines::add),
          () -> "Expected IllegalArgumentException for spec: '" + spec + "'");
    }
  }

  @Test
  void testWorldExposesRandomCallCountAndSeed() {
    World world = TestWorlds.flatSinglePlayer(64);
    long initialCalls = world.getRandomCallCount();
    long initialSeed = world.getRandomSeed();
    assertEquals(((RandomState.LegacyLcg) world.getRandomState()).seed(), initialSeed);

    world.getRandom().nextInt();
    world.getRandom().nextDouble();

    assertEquals(initialCalls + 3L, world.getRandomCallCount());
    assertNotEquals(initialSeed, world.getRandomSeed());
    assertEquals(((RandomState.LegacyLcg) world.getRandomState()).seed(), world.getRandomSeed());
  }
}
