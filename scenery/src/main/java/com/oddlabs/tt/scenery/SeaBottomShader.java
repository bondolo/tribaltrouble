package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.shader.FogShader;
import com.oddlabs.tt.engine.render.shader.Shader;
import com.oddlabs.tt.engine.render.shader.ShaderProgram;

/// Renders the ocean floor scenery with detail texturing and atmospheric fog.
final class SeaBottomShader extends ShaderProgram implements FogShader {

  static final float SHADING_FADE_START_WORLD_SCALE = ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE;
  static final float SHADING_FADE_END_WORLD_SCALE = 1.25f;

  private interface Uniforms {
    String MODEL_VIEW_MATRIX = Shader.Uniforms.MODEL_VIEW_MATRIX;
    String TEXTURE_1 = "u_texture1"; // Detail texture
    String TEXTURE_NORMAL = "u_textureNormal"; // Detail normal texture
    String BASE_COLOR_LINEAR = "u_baseColorLinear";
    String BASE_COLOR_SRGB = "u_baseColorSrgb";
    String WORLD_SIZE = "u_worldSize";
    String DETAIL_SCALE = "u_detailScale";
  }

  private static final String VERTEX_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + """
          layout(location = 0) in vec3 in_Position;

          uniform mat4 u_modelViewMatrix;
          uniform float u_detailScale;

          out vec2 v_texCoordDetail;
          out vec2 v_worldPos;
          out float v_fogDist;

          void main() {
              vec4 worldPosition = u_modelViewMatrix * vec4(in_Position, 1.0);
              gl_Position = u_projectionMatrix * worldPosition;

              v_worldPos = in_Position.xy;
              v_texCoordDetail = in_Position.xy * u_detailScale;
              v_fogDist = length(worldPosition.xyz);
          }
          """;

  /// Shared GLSL helpers keeping terrain ocean-floor shading continuous with the outer {@link SeaBottom} rings.
  static final String SEABOTTOM_SHADING_FUNCTIONS =
      """
      const float PI = 3.14159265358979;
      const float GRAVITY = 9.81;
      const float CAUSTICS_MAX_DEPTH = 8.0;

      vec3 toLinear(vec3 c) {
          vec3 safe = max(c, vec3(0.0));
          return mix(safe / 12.92, pow((safe + vec3(0.055)) / 1.055, vec3(2.4)), step(vec3(0.04045), safe));
      }

      float getWaveHeight(vec2 worldPos) {
          if (u_waveAmpSteep[0].x < 0.0001) {
              return 0.0;
          }
          float waveZ = 0.0;
          for (int i = 0; i < 3; i++) {
              float waveLength = u_waveDirLength[i].z;
              vec2 waveDir = u_waveDirLength[i].xy;
              float waveAmplitude = u_waveAmpSteep[i].x;

              float k = 2.0 * PI / waveLength;
              float omega = sqrt(GRAVITY * k);
              float phase = k * dot(waveDir, worldPos) - omega * u_waveTime;
              waveZ += waveAmplitude * sin(phase);
          }
          return waveZ;
      }

      float computeSeaBottomDetailMod(vec4 detailNorm) {
          vec3 lightDir = normalize(u_lightDirection.xyz);
          vec3 N = normalize(vec3((detailNorm.xy - 0.5) * 2.0, detailNorm.z));
          float diffuseMod = 1.0 + 0.30 * (dot(N, lightDir) - lightDir.z);
          return mix(1.0, diffuseMod, detailNorm.a * 0.4);
      }

      float computeUnderwaterCaustics(vec2 worldPos) {
          float causticsTime = u_waveTime * 0.05;
          vec2 uv1 = worldPos * 0.15 + vec2(causticsTime * 0.08, causticsTime * 0.05);
          vec2 uv2 = worldPos * 0.12 - vec2(causticsTime * 0.06, causticsTime * 0.10);

          float h1 = 0.0;
          float h2 = 0.0;
          for (int i = 0; i < 3; i++) {
              float waveLength = u_waveDirLength[i].z;
              vec2 waveDir = u_waveDirLength[i].xy;
              float waveAmplitude = u_waveAmpSteep[i].x;

              float k = 2.0 * PI / waveLength;
              float omegaTime = sqrt(GRAVITY * k) * u_waveTime;
              h1 += waveAmplitude * sin(k * dot(waveDir, uv1) - omegaTime);
              h2 += waveAmplitude * sin(k * dot(waveDir, uv2) - omegaTime);
          }

          float c = max(0.0, 1.0 - abs(h1 - h2));
          c *= c;
          c *= c;
          c *= c;
          c *= c;
          return c;
      }
      """;

  static final String FRAGMENT_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + FOG_FUNCTION
          + SEABOTTOM_SHADING_FUNCTIONS
          + """
          uniform sampler2D u_texture1; // Detail texture
          uniform sampler2D u_textureNormal; // Detail normal texture
          uniform vec3 u_baseColorLinear;
          uniform vec3 u_baseColorSrgb;
          uniform float u_worldSize;
          uniform float u_detailScale;

          in vec2 v_texCoordDetail;
          in vec2 v_worldPos;
          in float v_fogDist;

          layout(location = 0) out vec4 out_FragColor;

          void main() {
              vec3 color = u_baseColorLinear;
              float distFromCenter = length(v_worldPos - vec2(u_worldSize * 0.5));
          """
          + "    float shadingFade = 1.0 - smoothstep(u_worldSize * "
          + SHADING_FADE_START_WORLD_SCALE
          + ", u_worldSize * "
          + SHADING_FADE_END_WORLD_SCALE
          + ", distFromCenter);\n"
          + """
              if (shadingFade > 0.001) {
                  if (u_detailScale > 0.0001) {
                      vec4 detail = texture(u_texture1, v_texCoordDetail);
                      vec4 detailNorm = texture(u_textureNormal, v_texCoordDetail);

                      // Decal blending in display/sRGB space matching legacy GL_DECAL contract.
                      vec3 srgbMixed = mix(u_baseColorSrgb, detail.rgb, detail.a * shadingFade);
                      color = toLinear(srgbMixed);

                      // Subtle micro-normal modulation under directional sun in world space
                      color *= mix(1.0, computeSeaBottomDetailMod(detailNorm), shadingFade);
                  }

                  // --- Underwater Caustics ---
                  float depthStatic = u_fogParams.w;
                  if (depthStatic > 0.0 && depthStatic < CAUSTICS_MAX_DEPTH && u_waveAmpSteep[0].x > 0.0001) {
                      float caustic = computeUnderwaterCaustics(v_worldPos);

                      float depthFade = 1.0 - depthStatic / CAUSTICS_MAX_DEPTH;
                      float causticFactor = caustic * depthFade * shadingFade;
                      color *= (1.0 + causticFactor * 0.35);
                  }
              }

              vec3 finalColor = applyFog(color, v_fogDist, 0.0, gl_FragCoord.xy);
              out_FragColor = vec4(finalColor, 1.0);
          }
          """;

  static final int UNIT_DETAIL = 1;
  static final int UNIT_DETAIL_NORMAL = 2;

  final int locModelViewMatrix;
  final int locBaseColorLinear;
  final int locBaseColorSrgb;
  final int locWorldSize;
  final int locDetailScale;

  SeaBottomShader() {
    super(VERTEX_SHADER, FRAGMENT_SHADER);
    link();
    locModelViewMatrix = getUniformLocation(Uniforms.MODEL_VIEW_MATRIX);
    locBaseColorLinear = getUniformLocation(Uniforms.BASE_COLOR_LINEAR);
    locBaseColorSrgb = getUniformLocation(Uniforms.BASE_COLOR_SRGB);
    locWorldSize = getUniformLocation(Uniforms.WORLD_SIZE);
    locDetailScale = getUniformLocation(Uniforms.DETAIL_SCALE);

    try (var _ = use()) {
      setUniform(getUniformLocation(Uniforms.TEXTURE_1), UNIT_DETAIL);
      setUniform(getUniformLocation(Uniforms.TEXTURE_NORMAL), UNIT_DETAIL_NORMAL);
    }
  }
}
