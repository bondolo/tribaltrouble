package com.oddlabs.tt.scenery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.simulation.SimulationConfig;
import com.oddlabs.util.Color;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/// Headless contract and color-parity tests for {@link LandscapeShader} and {@link SeaBottomShader} perimeter
/// continuity.
@NullMarked
final class SeaBottomPerimeterContinuityTest {
  private static final float EPSILON = 1e-5f;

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

  private static float smoothstep(float edge0, float edge1, float x) {
    float t = Math.clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
  }

  @Test
  void shadersShareSeabedHelpersAndExactSrgbTransfer() {
    assertTrue(SeaBottomShader.FRAGMENT_SHADER.contains(SeaBottomShader.SEABOTTOM_SHADING_FUNCTIONS));
    assertTrue(LandscapeShader.FRAGMENT_SHADER.contains(SeaBottomShader.SEABOTTOM_SHADING_FUNCTIONS));

    for (String shader : new String[] {SeaBottomShader.FRAGMENT_SHADER, LandscapeShader.FRAGMENT_SHADER}) {
      assertTrue(shader.contains("toSrgb("));
      assertTrue(shader.contains("toLinear("));
      assertTrue(shader.contains("computeSeaBottomDetailMod("));
      assertTrue(shader.contains("computeUnderwaterCaustics("));
      assertTrue(shader.contains("u_waveAmpSteep[0].x > 0.0001"));
      assertFalse(shader.contains("pow(color.rgb, vec3(1.0 / 2.2))"));
      assertFalse(shader.contains("pow(srgbMixed, vec3(2.2))"));
    }
    assertFalse(SeaBottomShader.SEABOTTOM_SHADING_FUNCTIONS.contains("pow(max(0.0, c), 16.0)"));
  }

  @Test
  void landscapeShaderBlendsSeaBottomBeforeDetailAndFadesWetnessBySubmerge() {
    String fragment = LandscapeShader.FRAGMENT_SHADER;
    assertFalse(fragment.contains("smoothstep(3.5, 5.5, depthStatic)"));
    assertTrue(fragment.contains("u_seaLevel * 0.55"));
    assertTrue(fragment.contains("u_seaLevel * 0.90"));

    int baseSrgbIdx = fragment.indexOf("vec3 baseSrgb = mix(diffuseColor.rgb, toSrgb(u_SeaBottomColor)");
    int detailMixIdx = fragment.indexOf("mix(baseSrgb, detailColor.rgb");
    assertTrue(baseSrgbIdx >= 0, "Expected sRGB SeaBottom blend into baseSrgb");
    assertTrue(detailMixIdx > baseSrgbIdx, "Expected detail decal mix after SeaBottom base blend");
    assertTrue(fragment.contains("float wetSurface = wetness * (1.0 - submerge);"));
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void submergeRampReachesUnityAtSeabedAcrossAllWorldSizes(int metersPerWorld) {
    float seaLevel = seaLevelFor(metersPerWorld);
    float edge0 = seaLevel * 0.55f;
    float edge1 = seaLevel * 0.90f;

    assertEquals(0.0f, smoothstep(edge0, edge1, 0.0f), EPSILON);
    assertEquals(0.0f, smoothstep(edge0, edge1, edge0), EPSILON);
    assertEquals(1.0f, smoothstep(edge0, edge1, seaLevel), EPSILON);
  }

  @ParameterizedTest
  @EnumSource(Terrain.class)
  void seaBottomColorRoundTripsThroughExactSrgbTransfer(Terrain terrain) {
    Color.Linear linear = SeaBottom.SEA_BOTTOM_COLOR.get(terrain);
    assertEquals(linear.r(), Color.toLinear(Color.toStandard(linear.r())), EPSILON);
    assertEquals(linear.g(), Color.toLinear(Color.toStandard(linear.g())), EPSILON);
    assertEquals(linear.b(), Color.toLinear(Color.toStandard(linear.b())), EPSILON);
  }
}
