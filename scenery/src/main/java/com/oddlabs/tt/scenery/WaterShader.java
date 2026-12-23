package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.shader.FogShader;
import com.oddlabs.tt.engine.render.shader.LitShader;
import com.oddlabs.tt.engine.render.shader.Shader;
import com.oddlabs.tt.engine.render.shader.ShaderProgram;

/// Renders inner island water patches with shoreline depth fade, detail ripples, ocean mask, and sky reflections.
final class WaterShader extends ShaderProgram implements FogShader, LitShader {

  private interface Uniforms {
    String MODEL_VIEW_MATRIX = Shader.Uniforms.MODEL_VIEW_MATRIX;
    String TEXTURE_0 = "u_texture0"; // Base water texture
    String TEXTURE_1 = "u_texture1"; // Detail Voronoi texture
    String ENABLE_DETAIL = "u_enableDetail";
    String CAMERA_POS = "u_cameraPos";
    String WATER_HEIGHT = "u_waterHeight";

    String HEIGHT_MAP = "u_HeightMap";
    String WORLD_SIZE = "u_WorldSize";
    String SKY_COLOR = "u_skyColor";
    String OCEAN_MASK = "u_oceanMask";

    // Sky and cloud reflection uniforms
    String CLOUD_TEXTURE_0 = "u_cloudTexture0";
    String CLOUD_TEXTURE_1 = "u_cloudTexture1";
    String INNER_OFFSET = "u_innerOffset";
    String OUTER_OFFSET = "u_outerOffset";
  }

  static final String GERSTNER_WAVE_FUNCTION =
      """
      const float PI = 3.14159265358979;
      const float GRAVITY = 9.81;

      void addGerstnerWave(int i, vec2 baseXY, float waveScale, inout vec3 disp, inout vec3 normal) {
          float waveLength = u_waveDirLength[i].z;
          vec2 waveDir = u_waveDirLength[i].xy;
          float waveAmplitude = u_waveAmpSteep[i].x;
          float waveSteepness = u_waveAmpSteep[i].y;

          float k = 2.0 * PI / waveLength;
          float omega = sqrt(GRAVITY * k);
          float phase = k * dot(waveDir, baseXY) - omega * u_waveTime;
          float s = sin(phase);
          float c = cos(phase);
          float A = waveAmplitude * waveScale;

          disp.x += waveSteepness * A * waveDir.x * c;
          disp.y += waveSteepness * A * waveDir.y * c;
          disp.z += A * s;

          float WA = k * A;
          normal.x -= WA * waveDir.x * c;
          normal.y -= WA * waveDir.y * c;
          normal.z -= waveSteepness * WA * s;
      }
      """;

  /// Shared fragment helpers keeping inner patches and outer ocean rings continuous across the island perimeter.
  static final String WATER_SHADING_FUNCTIONS =
      "float computeOceanAlpha(float baseAlpha, float distFromCenter, float worldSize) {\n"
          + "    return mix(baseAlpha, 1.0, smoothstep(worldSize * "
          + ConcentricRingMesh.OCEAN_ALPHA_START_WORLD_SCALE
          + ", worldSize * "
          + ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE
          + ", distFromCenter));\n"
          + "}\n"
          + """

              vec3 computeOceanBackscatter(bool isTropical, float distFromCenter, float worldSize) {
              float deepOceanFactor = smoothstep(worldSize * 0.20, worldSize * 0.65, distFromCenter);
              vec3 oceanBackscatter = isTropical ? vec3(0.025, 0.16, 0.25) : vec3(0.008, 0.045, 0.12);
              return oceanBackscatter * deepOceanFactor;
          }

          vec3 computeReflectedSkyGradient(bool isTropical, float horizonFactor) {
              return isTropical
                      ? mix(u_fogColor.rgb, u_skyColor, horizonFactor)
                      : mix(vec3(0.35, 0.20, 0.14), u_fogColor.rgb * 0.70, horizonFactor);
          }

          // Restrained Schlick Fresnel reflection (F0 = 0.02, capped at <= 0.25 to prevent milky washout)
          float computeWaterFresnel(float ndotv) {
              float t = clamp(1.0 - ndotv, 0.0, 1.0);
              float t2 = t * t;
              float F = 0.02 + 0.98 * (t2 * t2 * t);
              return min(F * 0.40, 0.25);
          }

          // Directional sun specular glints under 70 degree sun (6 squarings = pow(x, 64.0))
          vec3 computeWaterSpecular(vec3 normal, vec3 viewDir, bool isTropical) {
              vec3 lightDir = normalize(u_lightDirection.xyz);
              vec3 halfDir = normalize(lightDir + viewDir);
              float spec = max(dot(normal, halfDir), 0.0);
              spec *= spec;
              spec *= spec;
              spec *= spec;
              spec *= spec;
              spec *= spec;
              spec *= spec;
              float specIntensity = isTropical ? 0.35 : 0.12;
              vec3 specColor = isTropical ? vec3(1.0) : vec3(1.0, 0.85, 0.60);
              return specColor * (spec * specIntensity);
          }
          """;

  static final String VERTEX_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + GERSTNER_WAVE_FUNCTION
          + """
          layout(location = 0) in vec2 in_Position;
          layout(location = 4) in vec2 in_InstanceOffset;

          uniform mat4 u_modelViewMatrix;
          uniform float u_waterHeight;
          uniform float u_WorldSize;
          uniform sampler2D u_oceanMask;

          out VS_OUT {
              vec2 texCoord0;
              vec2 texCoord1;
              vec2 texCoordHeightmap;
              float fogDist;
              vec3 worldPos;
              vec3 normal;
          } vs_out;

          void main() {
              vec2 baseXY = in_InstanceOffset + in_Position;
              float baseZ = u_waterHeight;

              vec3 disp = vec3(0.0);
              vec3 normal = vec3(0.0, 0.0, 1.0);

              float waveScale = texture(u_oceanMask, (baseXY + 1.0) / u_WorldSize).r;
              if (u_waveAmpSteep[0].x > 0.0001 && waveScale > 0.001) {
                  addGerstnerWave(0, baseXY, waveScale, disp, normal);
                  addGerstnerWave(1, baseXY, waveScale, disp, normal);
                  addGerstnerWave(2, baseXY, waveScale, disp, normal);
              }

              vec3 worldPos = vec3(baseXY + disp.xy, baseZ + disp.z);
              vs_out.worldPos = worldPos;
              vs_out.normal   = normalize(normal);

              vec4 viewPosition = u_modelViewMatrix * vec4(worldPos, 1.0);
              gl_Position = u_projectionMatrix * viewPosition;

              vs_out.texCoord0 = (worldPos.xy * u_waterRepeatRate) + u_scrollOffsets.xy;
              vs_out.texCoord1 = (worldPos.xy * u_waterDetailRepeatRate) + u_scrollOffsets.zw;
              vs_out.texCoordHeightmap = (worldPos.xy + 1.0) / u_WorldSize;

              vs_out.fogDist = length(viewPosition.xyz);
          }
          """;

  static final String FRAGMENT_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + FOG_FUNCTION
          + """
          uniform sampler2D u_texture0;
          uniform sampler2D u_texture1;
          uniform sampler2D u_HeightMap;
          uniform bool u_enableDetail;
          uniform vec3 u_cameraPos;
          uniform float u_WorldSize;
          uniform vec3 u_skyColor;

          // Sky reflection uniforms
          uniform sampler2D u_cloudTexture0;
          uniform sampler2D u_cloudTexture1;
          uniform vec2 u_innerOffset;
          uniform vec2 u_outerOffset;
          """
          + WATER_SHADING_FUNCTIONS
          + """
          in VS_OUT {
              vec2 texCoord0;
              vec2 texCoord1;
              vec2 texCoordHeightmap;
              float fogDist;
              vec3 worldPos;
              vec3 normal;
          } fs_in;

          layout(location = 0) out vec4 out_FragColor;

          void main() {
              vec4 baseColor = texture(u_texture0, fs_in.texCoord0);

              // Soft shoreline alpha ramp to dissolve hard 2m triangle mesh intersection stairsteps
              vec2 closestPoint = clamp(fs_in.texCoordHeightmap, 0.0, 1.0);
              float terrainHeight = texture(u_HeightMap, closestPoint).r;
              float depth = fs_in.worldPos.z - terrainHeight;
              float shoreFade = smoothstep(0.0, 0.15, depth);
              float distFromCenter = length(fs_in.worldPos.xy - vec2(u_WorldSize * 0.5));
              float finalAlpha = computeOceanAlpha(baseColor.a, distFromCenter, u_WorldSize) * shoreFade;

              // Match LandscapeShader's 4% border blend band so detail and cloud reflections taper smoothly
              // to zero before handing off to the lightweight OuterWaterShader ring skirt.
              vec2 worldUv = fs_in.worldPos.xy / u_WorldSize;
              float distToEdge = min(min(worldUv.x, 1.0 - worldUv.x), min(worldUv.y, 1.0 - worldUv.y));
              float edgeBlend = smoothstep(0.0, 0.04, distToEdge);

              // Base water color in linear HDR space with subtle optical variation
              vec3 waterColor = pow(baseColor.rgb, vec3(2.2));
              bool isTropical = u_skyColor.b >= u_skyColor.r;
              if (u_enableDetail && edgeBlend > 0.001) {
                  vec4 detail = texture(u_texture1, fs_in.texCoord1);
                  float detailStrength = (isTropical ? 0.15 : 0.04) * edgeBlend;
                  waterColor = mix(waterColor, waterColor * detail.rgb, detail.a * detailStrength);
              }

              // Optical water backscattering in open ocean (vibrant tropical turquoise vs cold Nordic depth)
              waterColor += computeOceanBackscatter(isTropical, distFromCenter, u_WorldSize);

              // Surface normal driven purely by physical Gerstner waves
              vec3 normal = fs_in.normal;
              vec3 viewDir = normalize(u_cameraPos - fs_in.worldPos);

              // Dynamic reflection vector sampling sky gradient and cloud decks
              vec3 reflectDir = reflect(-viewDir, normal);
              float horizonFactor = clamp(reflectDir.z, 0.0, 1.0);
              vec3 reflectedSky = computeReflectedSkyGradient(isTropical, horizonFactor);

              if (reflectDir.z > 0.0 && edgeBlend > 0.001) {
                  // Dampen normal perturbation on cloud UVs to eliminate caustic-like shimmering
                  vec3 smoothReflect = reflect(-viewDir, normalize(mix(vec3(0.0, 0.0, 1.0), normal, 0.20)));
                  vec2 reflectUV0 = smoothReflect.xy * 0.08 + u_innerOffset;
                  vec2 reflectUV1 = smoothReflect.xy * 0.08 + u_outerOffset;
                  float cloud0 = texture(u_cloudTexture0, reflectUV0).r;
                  float cloud1 = texture(u_cloudTexture1, reflectUV1).r;
                  float cloudFactor = clamp(reflectDir.z * 1.5, 0.0, 1.0);
                  float cloudStrength = isTropical ? 1.0 : 0.40;
                  float cloudAlpha = (cloud0 * 0.20 + cloud1 * 0.12) * cloudFactor * cloudStrength * edgeBlend;
                  reflectedSky = mix(reflectedSky, vec3(1.0), cloudAlpha);
              }

              float reflectionFactor = computeWaterFresnel(max(dot(normal, viewDir), 0.0));
              vec3 finalRGB = mix(waterColor, reflectedSky, reflectionFactor);
              finalRGB += computeWaterSpecular(normal, viewDir, isTropical);

              vec3 finalColor = applyFog(finalRGB, fs_in.fogDist, fs_in.worldPos.z, gl_FragCoord.xy);
              out_FragColor = vec4(finalColor, finalAlpha);
          }
          """;

  static final int UNIT_BASE = 0;
  static final int UNIT_DETAIL = 1;
  static final int UNIT_HEIGHT_MAP = 2;
  static final int UNIT_CLOUD_0 = 3;
  static final int UNIT_CLOUD_1 = 4;
  static final int UNIT_OCEAN_MASK = 5;

  final int locModelViewMatrix;
  final int locEnableDetail;
  final int locCameraPos;
  final int locWaterHeight;
  final int locWorldSize;
  final int locSkyColor;
  final int locInnerOffset;
  final int locOuterOffset;

  WaterShader() {
    super(VERTEX_SHADER, FRAGMENT_SHADER);
    link();
    locModelViewMatrix = getUniformLocation(Uniforms.MODEL_VIEW_MATRIX);
    locEnableDetail = getUniformLocation(Uniforms.ENABLE_DETAIL);
    locCameraPos = getUniformLocation(Uniforms.CAMERA_POS);
    locWaterHeight = getUniformLocation(Uniforms.WATER_HEIGHT);
    locWorldSize = getUniformLocation(Uniforms.WORLD_SIZE);
    locSkyColor = getUniformLocation(Uniforms.SKY_COLOR);
    locInnerOffset = getUniformLocation(Uniforms.INNER_OFFSET);
    locOuterOffset = getUniformLocation(Uniforms.OUTER_OFFSET);

    try (var _ = use()) {
      setUniform(getUniformLocation(Uniforms.TEXTURE_0), UNIT_BASE);
      setUniform(getUniformLocation(Uniforms.TEXTURE_1), UNIT_DETAIL);
      setUniform(getUniformLocation(Uniforms.HEIGHT_MAP), UNIT_HEIGHT_MAP);
      setUniform(getUniformLocation(Uniforms.CLOUD_TEXTURE_0), UNIT_CLOUD_0);
      setUniform(getUniformLocation(Uniforms.CLOUD_TEXTURE_1), UNIT_CLOUD_1);
      setUniform(getUniformLocation(Uniforms.OCEAN_MASK), UNIT_OCEAN_MASK);
    }
  }
}
