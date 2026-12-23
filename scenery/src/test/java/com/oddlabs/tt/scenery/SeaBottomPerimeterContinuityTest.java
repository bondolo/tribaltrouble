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
  void shadersShareSeabedHelpersAndDropPerFragmentToSrgb() {
    String shared = SeaBottomShader.SEABOTTOM_SHADING_FUNCTIONS;
    assertTrue(SeaBottomShader.FRAGMENT_SHADER.contains(shared));
    assertTrue(LandscapeShader.FRAGMENT_SHADER.contains(shared));
    assertTrue(shared.contains("const float CAUSTICS_MAX_DEPTH = 8.0;"));
    assertFalse(shared.contains("toSrgb("));
    assertFalse(shared.contains("pow(max(0.0, c), 16.0)"));

    int causticsStart = shared.indexOf("float computeUnderwaterCaustics(vec2 worldPos)");
    assertTrue(causticsStart >= 0);
    String causticsBody = shared.substring(causticsStart);
    assertFalse(causticsBody.contains("getWaveHeight("));
    assertTrue(causticsBody.contains("for (int i = 0; i < 3; i++)"));
    assertTrue(causticsBody.contains("float omegaTime = sqrt(GRAVITY * k) * u_waveTime;"));

    for (String shader : new String[] {SeaBottomShader.FRAGMENT_SHADER, LandscapeShader.FRAGMENT_SHADER}) {
      assertFalse(shader.contains("toSrgb("));
      assertTrue(shader.contains("toLinear("));
      assertTrue(shader.contains("computeSeaBottomDetailMod("));
      assertTrue(shader.contains("computeUnderwaterCaustics("));
      assertTrue(shader.contains("depthStatic < CAUSTICS_MAX_DEPTH"));
      assertTrue(shader.contains("depthStatic / CAUSTICS_MAX_DEPTH"));
      assertTrue(shader.contains("u_waveAmpSteep[0].x > 0.0001"));
      assertFalse(shader.contains("pow(color.rgb, vec3(1.0 / 2.2))"));
      assertFalse(shader.contains("pow(srgbMixed, vec3(2.2))"));
    }
  }

  @Test
  void landscapeShaderUsesPreEncodedSrgbAndGatesDetailAndWaveHeight() {
    String fragment = LandscapeShader.FRAGMENT_SHADER;
    assertFalse(fragment.contains("smoothstep(3.5, 5.5, depthStatic)"));
    assertTrue(fragment.contains("u_seaLevel * 0.55"));
    assertTrue(fragment.contains("u_seaLevel * 0.90"));
    assertTrue(fragment.contains("float waveHeight = waveScale > 0.001 ? getWaveHeight(worldPos) * waveScale : 0.0;"));
    assertFalse(fragment.contains("uniform float u_DetailScale;"));

    int baseSrgbIdx = fragment.indexOf("vec3 baseSrgb = mix(diffuseColor.rgb, u_SeaBottomColorSrgb");
    int gateIdx = fragment.indexOf("if (u_DetailAlphaScale > 0.001) {");
    int detailFetchIdx = fragment.indexOf("detailColor = texture(u_DetailMap, fs_in.texCoord1);");
    int detailNormFetchIdx = fragment.indexOf("detailNormSample = texture(u_DetailNormalMap, fs_in.texCoord1);");
    int detailMixIdx = fragment.indexOf("mix(baseSrgb, detailColor.rgb");

    assertTrue(baseSrgbIdx >= 0, "Expected pre-encoded sRGB SeaBottom blend into baseSrgb");
    assertTrue(gateIdx > baseSrgbIdx, "Expected detail fetch gate after baseSrgb");
    assertTrue(detailFetchIdx > gateIdx, "Expected u_DetailMap fetch inside gate");
    assertTrue(detailNormFetchIdx > gateIdx, "Expected u_DetailNormalMap fetch inside gate");
    assertTrue(detailMixIdx > detailNormFetchIdx, "Expected detail decal mix inside gate");
    assertTrue(fragment.contains("vec4 detailColor = vec4(0.0);"));
    assertTrue(fragment.contains("vec4 detailNormSample = vec4(0.5, 0.5, 1.0, 0.0);"));
    assertTrue(fragment.contains("float wetSurface = wetness * (1.0 - submerge);"));
  }

  @Test
  void seaBottomShaderGatesDetailAndCausticsByShadingFade() {
    float islandCornerScale = (float) (Math.sqrt(2.0) / 2.0);
    assertEquals(
        ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE, SeaBottomShader.SHADING_FADE_START_WORLD_SCALE, EPSILON);
    assertTrue(SeaBottomShader.SHADING_FADE_START_WORLD_SCALE > islandCornerScale);
    assertTrue(SeaBottomShader.SHADING_FADE_END_WORLD_SCALE > SeaBottomShader.SHADING_FADE_START_WORLD_SCALE);
    assertTrue(SeaBottomShader.SHADING_FADE_END_WORLD_SCALE < ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE);

    String fragment = SeaBottomShader.FRAGMENT_SHADER;
    String expectedSmoothstep =
        "float shadingFade = 1.0 - smoothstep(u_worldSize * "
            + SeaBottomShader.SHADING_FADE_START_WORLD_SCALE
            + ", u_worldSize * "
            + SeaBottomShader.SHADING_FADE_END_WORLD_SCALE
            + ", distFromCenter);";
    assertTrue(fragment.contains(expectedSmoothstep), "Missing interpolated shadingFade smoothstep: " + fragment);
    assertTrue(fragment.contains("vec3 color = u_baseColorLinear;"));

    int fadeGateIdx = fragment.indexOf("if (shadingFade > 0.001) {");
    int detailFetchIdx = fragment.indexOf("texture(u_texture1, v_texCoordDetail)");
    int srgbMixIdx = fragment.indexOf("mix(u_baseColorSrgb, detail.rgb, detail.a * shadingFade)");
    int causticsCallIdx = fragment.indexOf("computeUnderwaterCaustics(v_worldPos)");
    assertTrue(fadeGateIdx >= 0);
    assertTrue(detailFetchIdx > fadeGateIdx);
    assertTrue(srgbMixIdx > detailFetchIdx);
    assertTrue(causticsCallIdx > srgbMixIdx);
  }

  @ParameterizedTest
  @ValueSource(ints = {256, 512, 1024})
  void shadingFadeIsFullOnPerimeterAndZeroBeforeOpaqueTransition(int metersPerWorld) {
    float fadeStart = metersPerWorld * SeaBottomShader.SHADING_FADE_START_WORLD_SCALE;
    float fadeEnd = metersPerWorld * SeaBottomShader.SHADING_FADE_END_WORLD_SCALE;
    float edgeRadius = metersPerWorld * 0.5f;
    float cornerRadius = (float) (metersPerWorld * Math.sqrt(2.0) / 2.0);

    assertEquals(1.0f, 1.0f - smoothstep(fadeStart, fadeEnd, edgeRadius), EPSILON);
    assertEquals(1.0f, 1.0f - smoothstep(fadeStart, fadeEnd, cornerRadius), EPSILON);
    assertEquals(0.0f, 1.0f - smoothstep(fadeStart, fadeEnd, fadeEnd), EPSILON);

    float alphaBlendAtFadeEnd =
        smoothstep(
            metersPerWorld * ConcentricRingMesh.OCEAN_ALPHA_START_WORLD_SCALE,
            metersPerWorld * ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE,
            fadeEnd);
    float nativeAlpha = 0.5f + (1.0f - 0.5f) * alphaBlendAtFadeEnd;
    float vikingAlpha = 0.6f + (1.0f - 0.6f) * alphaBlendAtFadeEnd;
    assertTrue(nativeAlpha > 0.92f, "Expected Native ocean alpha > 0.92 at fadeEnd, got " + nativeAlpha);
    assertTrue(vikingAlpha > 0.92f, "Expected Viking ocean alpha > 0.92 at fadeEnd, got " + vikingAlpha);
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
    Color.Standard srgb = SeaBottom.seaBottomColor(terrain);
    Color.Linear linear = srgb.linear();
    assertEquals(linear.r(), Color.toLinear(Color.toStandard(linear.r())), EPSILON);
    assertEquals(linear.g(), Color.toLinear(Color.toStandard(linear.g())), EPSILON);
    assertEquals(linear.b(), Color.toLinear(Color.toStandard(linear.b())), EPSILON);
    assertEquals(srgb.r(), Color.toStandard(linear.r()), EPSILON);
    assertEquals(srgb.g(), Color.toStandard(linear.g()), EPSILON);
    assertEquals(srgb.b(), Color.toStandard(linear.b()), EPSILON);
  }
}
