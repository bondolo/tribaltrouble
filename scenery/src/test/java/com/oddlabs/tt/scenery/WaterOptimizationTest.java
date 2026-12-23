package com.oddlabs.tt.scenery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.simulation.landscape.HeightMap;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/// Headless contract tests for {@link ConcentricRingMesh} partitioning and split water shader sources.
@NullMarked
final class WaterOptimizationTest {
  private static final float HORIZON_RADIUS = 6000f;
  private static final int RING_MESH_SUBDIV_AXIS = 64;
  private static final int NUM_WATER_RINGS = 6;
  private static final float EPSILON = 1e-3f;

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void concentricRingMeshPartitionsBlendedAndOpaqueBandsSafely(int metersPerWorld) {
    int gridUnitsPerWorld = metersPerWorld / HeightMap.METERS_PER_UNIT_GRID;
    ConcentricRingMesh.RingMeshData data =
        ConcentricRingMesh.buildMeshData(gridUnitsPerWorld, metersPerWorld, HORIZON_RADIUS, RING_MESH_SUBDIV_AXIS);

    int expectedVertexCount = 4 * gridUnitsPerWorld + NUM_WATER_RINGS * RING_MESH_SUBDIV_AXIS;
    assertEquals(expectedVertexCount * 2, data.xyPositions().length);

    float halfWorld = metersPerWorld * 0.5f;
    float waveStartRadius = metersPerWorld * ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE;
    int ringZeroVertices = 4 * gridUnitsPerWorld;
    for (int i = 0; i < ringZeroVertices; i++) {
      float x = data.xyPositions()[i * 2];
      float y = data.xyPositions()[i * 2 + 1];
      assertTrue(x >= -EPSILON && x <= metersPerWorld + EPSILON, "Ring 0 X out of bounds: " + x);
      assertTrue(y >= -EPSILON && y <= metersPerWorld + EPSILON, "Ring 0 Y out of bounds: " + y);
      float distFromCenter = (float) Math.hypot(x - halfWorld, y - halfWorld);
      assertTrue(
          distFromCenter <= waveStartRadius + EPSILON,
          "Ring 0 vertex distance exceeds wave attenuation start: " + distFromCenter + " > " + waveStartRadius);
    }

    int blendedCount = data.blendedIndexCount();
    int totalCount = data.indices().length;
    assertEquals(0, totalCount % 3);
    assertEquals(0, blendedCount % 3);
    assertTrue(blendedCount > 0, "Expected near rings to remain alpha-blended");
    assertTrue(blendedCount < totalCount, "Expected far rings to be marked opaque");

    float opaqueThreshold = ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE * metersPerWorld;
    float chordCosine = (float) Math.cos(Math.PI / RING_MESH_SUBDIV_AXIS);
    for (int i = blendedCount; i < totalCount; i++) {
      int vertexIndex = data.indices()[i] & 0xFFFF;
      float x = data.xyPositions()[vertexIndex * 2];
      float y = data.xyPositions()[vertexIndex * 2 + 1];
      float distFromCenter = (float) Math.hypot(x - halfWorld, y - halfWorld);
      assertTrue(
          distFromCenter > opaqueThreshold,
          "Opaque triangle vertex inside opaque threshold: " + distFromCenter + " <= " + opaqueThreshold);
      assertTrue(
          distFromCenter * chordCosine >= opaqueThreshold - EPSILON,
          "Opaque ring chord dips inside opaque threshold: "
              + (distFromCenter * chordCosine)
              + " < "
              + opaqueThreshold);
    }
  }

  @Test
  void smallHorizonRadiusKeepsAllRingBandsBlended() {
    int metersPerWorld = 256;
    int gridUnitsPerWorld = metersPerWorld / HeightMap.METERS_PER_UNIT_GRID;
    float smallRadius = 300f;
    ConcentricRingMesh.RingMeshData data =
        ConcentricRingMesh.buildMeshData(gridUnitsPerWorld, metersPerWorld, smallRadius, RING_MESH_SUBDIV_AXIS);

    assertEquals(data.indices().length, data.blendedIndexCount());
  }

  @Test
  void outerWaterShaderOmitsShorelineDetailCloudAndMaskOperations() {
    String combined = OuterWaterShader.VERTEX_SHADER + "\n" + OuterWaterShader.FRAGMENT_SHADER;
    assertFalse(combined.contains("u_HeightMap"));
    assertFalse(combined.contains("u_oceanMask"));
    assertFalse(combined.contains("u_texture1"));
    assertFalse(combined.contains("u_cloudTexture0"));
    assertFalse(combined.contains("u_cloudTexture1"));
    assertFalse(combined.contains("in_InstanceOffset"));
    assertFalse(combined.contains("out_MaskColor"));

    assertTrue(combined.contains("u_texture0"));
    assertTrue(combined.contains("addGerstnerWave"));
    assertTrue(combined.contains("applyFog"));
    assertTrue(combined.contains("u_WorldSize"));
    assertTrue(combined.contains("u_skyColor"));
    assertTrue(combined.contains("computeOceanAlpha"));
    assertTrue(combined.contains("computeOceanBackscatter"));
    assertTrue(combined.contains("computeReflectedSkyGradient"));
    assertTrue(combined.contains("computeWaterFresnel"));
    assertTrue(combined.contains("computeWaterSpecular"));
  }

  @Test
  void innerWaterShaderRetainsShorelineDetailAndDropsMaskOutput() {
    String combined = WaterShader.VERTEX_SHADER + "\n" + WaterShader.FRAGMENT_SHADER;
    assertTrue(combined.contains("u_HeightMap"));
    assertTrue(combined.contains("u_oceanMask"));
    assertTrue(combined.contains("u_texture1"));
    assertTrue(combined.contains("u_cloudTexture0"));
    assertTrue(combined.contains("u_cloudTexture1"));
    assertTrue(combined.contains("edgeBlend"));
    assertTrue(combined.contains("addGerstnerWave"));
    assertTrue(combined.contains("applyFog"));

    assertFalse(combined.contains("out_MaskColor"));
    assertFalse(combined.contains("in_InstanceOffset.z"));
  }

  @Test
  void waterShadersShareRampMultipliersWithConcentricRingMesh() {
    assertTrue(
        WaterShader.WATER_SHADING_FUNCTIONS.contains(
            "worldSize * " + ConcentricRingMesh.OCEAN_ALPHA_START_WORLD_SCALE));
    assertTrue(
        WaterShader.WATER_SHADING_FUNCTIONS.contains("worldSize * " + ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE));
    assertTrue(
        OuterWaterShader.VERTEX_SHADER.contains(
            "u_WorldSize * " + ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE));
    assertTrue(
        OuterWaterShader.VERTEX_SHADER.contains(
            "u_WorldSize * " + ConcentricRingMesh.WAVE_ATTENUATION_END_WORLD_SCALE));
    assertTrue(
        OuterWaterShader.FRAGMENT_SHADER.contains(
            "u_WorldSize * " + ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE));
    assertTrue(
        OuterWaterShader.FRAGMENT_SHADER.contains(
            "u_WorldSize * " + ConcentricRingMesh.WAVE_ATTENUATION_END_WORLD_SCALE));
  }
}
