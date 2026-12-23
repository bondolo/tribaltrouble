package com.oddlabs.tt.scenery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.simulation.SimulationConfig;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/// Headless unit tests for parallax-aware {@link SeaBottom} horizon band culling.
@NullMarked
final class SeaBottomCullingTest {
  private static final float HORIZON_RADIUS = 6000f;
  private static final int RING_MESH_SUBDIV_AXIS = 64;

  private static float seaLevelFor(int metersPerWorld) {
    int heightScale =
        switch (metersPerWorld) {
          case 256 -> 32;
          case 512 -> 48;
          case 1024 -> 64;
          default -> throw new IllegalArgumentException("Unexpected world size: " + metersPerWorld);
        };
    return heightScale * SimulationConfig.SEA_LEVEL;
  }

  private static ConcentricRingMesh.BandBounds buildBounds(int metersPerWorld, float horizonRadius) {
    int gridUnitsPerWorld = metersPerWorld / HeightMap.METERS_PER_UNIT_GRID;
    ConcentricRingMesh.RingMeshData data =
        ConcentricRingMesh.buildMeshData(gridUnitsPerWorld, metersPerWorld, horizonRadius, RING_MESH_SUBDIV_AXIS);
    return data.toBandBounds(metersPerWorld, seaLevelFor(metersPerWorld));
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void drawWaterDisabledDrawsFullHorizon(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    float seaLevel = bounds.seaLevelMeters();
    float halfWorld = metersPerWorld * 0.5f;
    float[] altitudes = {seaLevel + 1.6f, 25f, 100f};

    for (float camZ : altitudes) {
      assertEquals(
          bounds.totalIndexCount(),
          SeaBottom.selectIndexCount(false, bounds, halfWorld, halfWorld, camZ),
          "Expected full horizon when draw_water is disabled at camZ=" + camZ);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void highAltitudeConvergesToBlendedIndexCount(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    assertTrue(bounds.blendedIndexCount() < bounds.totalIndexCount());
    assertEquals(0, bounds.blendedIndexCount() % 3);

    float halfWorld = metersPerWorld * 0.5f;
    float[] altitudes = {50f, 100f};
    float[] camXPositions = {halfWorld, metersPerWorld};

    for (float camZ : altitudes) {
      for (float camX : camXPositions) {
        assertEquals(
            bounds.blendedIndexCount(),
            SeaBottom.selectIndexCount(true, bounds, camX, halfWorld, camZ),
            "Expected blendedIndexCount at high altitude camX=" + camX + " camZ=" + camZ);
      }
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void lowAltitudeExpandsPastBlendedBandsForParallaxSafety(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    float seaLevel = bounds.seaLevelMeters();
    float halfWorld = metersPerWorld * 0.5f;
    float camX = metersPerWorld;
    float camY = halfWorld;
    float camZ = seaLevel + 1.6f;

    int selected = SeaBottom.selectIndexCount(true, bounds, camX, camY, camZ);
    assertEquals(0, selected % 3);
    assertTrue(
        selected > bounds.blendedIndexCount(),
        "Expected low-altitude parallax to retain bands beyond blendedIndexCount");

    if (selected < bounds.totalIndexCount()) {
      float camRadius = (float) Math.hypot(camX - halfWorld, camY - halfWorld);
      float opaqueRadius =
          ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE * metersPerWorld + SeaBottom.WAVE_DISPLACEMENT_MARGIN;
      float requiredRadius = opaqueRadius + (opaqueRadius + camRadius) * (seaLevel / 1.6f);
      float selectedOuterChord = outerChordForIndexCount(bounds, selected);
      assertTrue(
          selectedOuterChord >= requiredRadius,
          "Selected band outer chord " + selectedOuterChord + " < required parallax radius " + requiredRadius);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void indexCountIsMonotonicallyNonIncreasingWithAltitude(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    float seaLevel = bounds.seaLevelMeters();
    float halfWorld = metersPerWorld * 0.5f;
    float[] altitudes = {seaLevel + 1.6f, 10f, 15f, 25f, 50f, 100f};

    int previous = bounds.totalIndexCount();
    for (float camZ : altitudes) {
      int selected = SeaBottom.selectIndexCount(true, bounds, metersPerWorld, halfWorld, camZ);
      assertEquals(0, selected % 3);
      assertTrue(selected >= bounds.blendedIndexCount());
      assertTrue(selected <= bounds.totalIndexCount());
      assertTrue(selected <= previous, "Expected non-increasing index count at camZ=" + camZ);
      previous = selected;
    }
  }

  @Test
  void underwaterZeroClearanceAndDegenerateHeightsFallBackToFullMesh() {
    ConcentricRingMesh.BandBounds bounds = buildBounds(512, HORIZON_RADIUS);
    float seaLevel = bounds.seaLevelMeters();
    float[] degenerateAltitudes = {seaLevel, 0f, -5f, seaLevel + 1e-6f, Float.NaN};

    for (float camZ : degenerateAltitudes) {
      assertEquals(
          bounds.totalIndexCount(),
          SeaBottom.selectIndexCount(true, bounds, 256f, 256f, camZ),
          "Expected full mesh fallback for camZ=" + camZ);
    }
  }

  @Test
  void smallHorizonRadiusAllBlendedDrawsFullMesh() {
    ConcentricRingMesh.BandBounds bounds = buildBounds(256, 300f);
    assertEquals(bounds.totalIndexCount(), bounds.blendedIndexCount());

    assertEquals(
        bounds.totalIndexCount(), SeaBottom.selectIndexCount(true, bounds, 128f, 128f, bounds.seaLevelMeters() + 1.6f));
    assertEquals(bounds.totalIndexCount(), SeaBottom.selectIndexCount(true, bounds, 128f, 128f, 100f));
    assertEquals(bounds.totalIndexCount(), SeaBottom.selectIndexCount(false, bounds, 128f, 128f, 100f));
  }

  @Test
  void zeroSeaLevelUsesBlendedIndexCountAboveSurfaceAndFullMeshAtOrBelow() {
    int metersPerWorld = 512;
    int gridUnitsPerWorld = metersPerWorld / HeightMap.METERS_PER_UNIT_GRID;
    ConcentricRingMesh.BandBounds bounds =
        ConcentricRingMesh.buildMeshData(gridUnitsPerWorld, metersPerWorld, HORIZON_RADIUS, RING_MESH_SUBDIV_AXIS)
            .toBandBounds(metersPerWorld, 0f);

    assertEquals(bounds.blendedIndexCount(), SeaBottom.selectIndexCount(true, bounds, 256f, 256f, 0.5f));
    assertEquals(bounds.blendedIndexCount(), SeaBottom.selectIndexCount(true, bounds, 512f, 256f, 100f));
    assertEquals(bounds.totalIndexCount(), SeaBottom.selectIndexCount(true, bounds, 256f, 256f, 0f));
    assertEquals(bounds.totalIndexCount(), SeaBottom.selectIndexCount(true, bounds, 256f, 256f, -1f));
    assertEquals(bounds.totalIndexCount(), SeaBottom.selectIndexCount(false, bounds, 256f, 256f, 100f));
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void indexCountForRadiusNeverDropsBelowBlendedIndexCount(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    assertEquals(bounds.blendedIndexCount(), bounds.indexCountForRadius(0f));
    assertEquals(bounds.blendedIndexCount(), bounds.indexCountForRadius(bounds.bandOuterChordRadii()[0] * 0.5f));
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void bandBoundsPartitionInvariants(int metersPerWorld) {
    ConcentricRingMesh.BandBounds bounds = buildBounds(metersPerWorld, HORIZON_RADIUS);
    int[] endCounts = bounds.bandEndIndexCounts();
    float[] chordRadii = bounds.bandOuterChordRadii();
    assertEquals(endCounts.length, chordRadii.length);

    int prevCount = 0;
    float prevRadius = 0f;
    boolean containsBlendedBoundary = false;
    for (int i = 0; i < endCounts.length; i++) {
      assertEquals(0, endCounts[i] % 3);
      assertTrue(endCounts[i] > prevCount, "bandEndIndexCounts must strictly increase at band " + i);
      assertTrue(chordRadii[i] > prevRadius, "bandOuterChordRadii must strictly increase at band " + i);
      if (endCounts[i] == bounds.blendedIndexCount()) {
        containsBlendedBoundary = true;
      }
      prevCount = endCounts[i];
      prevRadius = chordRadii[i];
    }

    assertEquals(bounds.totalIndexCount(), endCounts[endCounts.length - 1]);
    assertTrue(containsBlendedBoundary, "blendedIndexCount must align to a band boundary");
  }

  private static float outerChordForIndexCount(ConcentricRingMesh.BandBounds bounds, int indexCount) {
    int[] endCounts = bounds.bandEndIndexCounts();
    for (int i = 0; i < endCounts.length; i++) {
      if (endCounts[i] == indexCount) {
        return bounds.bandOuterChordRadii()[i];
      }
    }
    throw new AssertionError("Index count does not match any band end: " + indexCount);
  }
}
