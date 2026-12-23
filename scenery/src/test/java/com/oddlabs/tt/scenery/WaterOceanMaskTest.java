package com.oddlabs.tt.scenery;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Headless unit tests for {@link Water#buildOceanMask} primitive flood-fill behavior.
@NullMarked
final class WaterOceanMaskTest {
  private static final float SEA_LEVEL = 4.0f;

  private static void assertMask(float[] expected, float[] actual) {
    assertEquals(expected.length, actual.length);
    for (int i = 0; i < expected.length; i++) {
      assertEquals(expected[i], actual[i], "Mismatch at cell index " + i);
    }
  }

  @Test
  void perimeterWaterFloodFillsConnectedOceanAndExcludesInlandLake() {
    int size = 7;
    // 0 = water (below sea level), 1 = land (above sea level)
    int[] layout = {
      0, 0, 0, 0, 0, 0, 0,
      0, 1, 1, 1, 1, 1, 0,
      0, 1, 1, 0, 1, 1, 0,
      0, 1, 1, 1, 1, 1, 0,
      0, 1, 0, 1, 1, 1, 0,
      0, 0, 0, 1, 1, 1, 0,
      0, 0, 0, 0, 0, 0, 0,
    };
    float[] expected = {
      1, 1, 1, 1, 1, 1, 1,
      1, 0, 0, 0, 0, 0, 1,
      1, 0, 0, 0, 0, 0, 1,
      1, 0, 0, 0, 0, 0, 1,
      1, 0, 1, 0, 0, 0, 1,
      1, 1, 1, 0, 0, 0, 1,
      1, 1, 1, 1, 1, 1, 1,
    };

    float[] actual = Water.buildOceanMask(size, SEA_LEVEL, (x, y) -> layout[y * size + x] == 0 ? 1.0f : 6.0f);
    assertMask(expected, actual);
  }

  @Test
  void orthogonalNeighborsOnlyDoNotLeakDiagonally() {
    int size = 4;
    int[] layout = {
      0, 1, 1, 1,
      1, 0, 1, 1,
      1, 1, 1, 1,
      1, 1, 1, 1,
    };
    float[] expected = {
      1, 0, 0, 0,
      0, 0, 0, 0,
      0, 0, 0, 0,
      0, 0, 0, 0,
    };

    float[] actual = Water.buildOceanMask(size, SEA_LEVEL, (x, y) -> layout[y * size + x] == 0 ? 2.0f : 5.0f);
    assertMask(expected, actual);
  }

  @Test
  void exactSeaLevelCountsAsLand() {
    int size = 3;
    float[] heights = {
      SEA_LEVEL, SEA_LEVEL, SEA_LEVEL,
      SEA_LEVEL, 0.0f, SEA_LEVEL,
      SEA_LEVEL, SEA_LEVEL, SEA_LEVEL,
    };
    float[] expected = new float[9];

    float[] actual = Water.buildOceanMask(size, SEA_LEVEL, (x, y) -> heights[y * size + x]);
    assertMask(expected, actual);
  }

  @Test
  void allLandAllWaterAndSingleCellBoundaryCases() {
    assertMask(new float[9], Water.buildOceanMask(3, SEA_LEVEL, (_, _) -> 10.0f));
    assertMask(new float[] {1, 1, 1, 1, 1, 1, 1, 1, 1}, Water.buildOceanMask(3, SEA_LEVEL, (_, _) -> 0.0f));
    assertMask(new float[] {1.0f}, Water.buildOceanMask(1, SEA_LEVEL, (_, _) -> 1.0f));
    assertMask(new float[] {0.0f}, Water.buildOceanMask(1, SEA_LEVEL, (_, _) -> SEA_LEVEL));
  }
}
