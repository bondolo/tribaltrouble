package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.shader.FogShader;
import com.oddlabs.tt.engine.render.shader.LitShader;
import com.oddlabs.tt.engine.render.shader.Shader;
import com.oddlabs.tt.engine.render.shader.ShaderProgram;

/// Lightweight shader for the outer concentric ocean ring skirt omitting shoreline depth, detail, mask, and cloud
/// fetches.
final class OuterWaterShader extends ShaderProgram implements FogShader, LitShader {

  private interface Uniforms {
    String MODEL_VIEW_MATRIX = Shader.Uniforms.MODEL_VIEW_MATRIX;
    String TEXTURE_0 = "u_texture0";
    String CAMERA_POS = "u_cameraPos";
    String WORLD_SIZE = "u_WorldSize";
    String SKY_COLOR = "u_skyColor";
  }

  static final String VERTEX_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + WaterShader.GERSTNER_WAVE_FUNCTION
          + """
          layout(location = 0) in vec3 in_Position;

          uniform mat4 u_modelViewMatrix;
          uniform float u_WorldSize;

          out VS_OUT {
              vec2 texCoord0;
              float fogDist;
              vec3 worldPos;
              vec3 normal;
          } vs_out;

          void main() {
              vec2 baseXY = in_Position.xy;
              vec3 disp = vec3(0.0);
              vec3 normal = vec3(0.0, 0.0, 1.0);

              float distFromCenter = length(baseXY - vec2(u_WorldSize * 0.5));
              // Taper waves smoothly to zero across the outer horizon skirt while staying 1.0 along Ring 0.
          """
          + "float waveScale = 1.0 - smoothstep(u_WorldSize * "
          + ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE
          + ", u_WorldSize * "
          + ConcentricRingMesh.WAVE_ATTENUATION_END_WORLD_SCALE
          + ", distFromCenter);\n"
          + """
              if (u_waveAmpSteep[0].x > 0.0001 && waveScale > 0.001) {
                  addGerstnerWave(0, baseXY, waveScale, disp, normal);
                  addGerstnerWave(1, baseXY, waveScale, disp, normal);
                  addGerstnerWave(2, baseXY, waveScale, disp, normal);
              }

              vec3 worldPos = vec3(baseXY + disp.xy, in_Position.z + disp.z);
              vs_out.worldPos = worldPos;
              vs_out.normal   = normalize(normal);

              vec4 viewPosition = u_modelViewMatrix * vec4(worldPos, 1.0);
              gl_Position = u_projectionMatrix * viewPosition;

              vs_out.texCoord0 = (worldPos.xy * u_waterRepeatRate) + u_scrollOffsets.xy;
              vs_out.fogDist = length(viewPosition.xyz);
          }
          """;

  static final String FRAGMENT_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + FOG_FUNCTION
          + """
          uniform sampler2D u_texture0;
          uniform vec3 u_cameraPos;
          uniform float u_WorldSize;
          uniform vec3 u_skyColor;
          """
          + WaterShader.WATER_SHADING_FUNCTIONS
          + """
          in VS_OUT {
              vec2 texCoord0;
              float fogDist;
              vec3 worldPos;
              vec3 normal;
          } fs_in;

          layout(location = 0) out vec4 out_FragColor;

          void main() {
              vec4 baseColor = texture(u_texture0, fs_in.texCoord0);
              float distFromCenter = length(fs_in.worldPos.xy - vec2(u_WorldSize * 0.5));
              float finalAlpha = computeOceanAlpha(baseColor.a, distFromCenter, u_WorldSize);
              bool isTropical = u_skyColor.b >= u_skyColor.r;

              vec3 waterColor = pow(baseColor.rgb, vec3(2.2));
              waterColor += computeOceanBackscatter(isTropical, distFromCenter, u_WorldSize);

              vec3 normal = fs_in.normal;
              vec3 viewDir = normalize(u_cameraPos - fs_in.worldPos);
              float ndotvRaw = dot(normal, viewDir);
              float horizonFactor = clamp(2.0 * ndotvRaw * normal.z - viewDir.z, 0.0, 1.0);
              vec3 reflectedSky = computeReflectedSkyGradient(isTropical, horizonFactor);

              float reflectionFactor = computeWaterFresnel(max(ndotvRaw, 0.0));
              vec3 finalRGB = mix(waterColor, reflectedSky, reflectionFactor);

          """
          + "float specFade = 1.0 - smoothstep(u_WorldSize * "
          + ConcentricRingMesh.WAVE_ATTENUATION_START_WORLD_SCALE
          + ", u_WorldSize * "
          + ConcentricRingMesh.WAVE_ATTENUATION_END_WORLD_SCALE
          + ", distFromCenter);\n"
          + """
              if (specFade > 0.001) {
                  finalRGB += computeWaterSpecular(normal, viewDir, isTropical) * specFade;
              }

              vec3 finalColor = applyFog(finalRGB, fs_in.fogDist, fs_in.worldPos.z, gl_FragCoord.xy);
              out_FragColor = vec4(finalColor, finalAlpha);
          }
          """;

  final int locModelViewMatrix;
  final int locCameraPos;
  final int locWorldSize;
  final int locSkyColor;

  OuterWaterShader() {
    super(VERTEX_SHADER, FRAGMENT_SHADER);
    link();
    locModelViewMatrix = getUniformLocation(Uniforms.MODEL_VIEW_MATRIX);
    locCameraPos = getUniformLocation(Uniforms.CAMERA_POS);
    locWorldSize = getUniformLocation(Uniforms.WORLD_SIZE);
    locSkyColor = getUniformLocation(Uniforms.SKY_COLOR);

    try (var _ = use()) {
      setUniform(getUniformLocation(Uniforms.TEXTURE_0), WaterShader.UNIT_BASE);
    }
  }
}
