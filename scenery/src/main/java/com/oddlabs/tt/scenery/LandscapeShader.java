package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.shader.FogShader;
import com.oddlabs.tt.engine.render.shader.LitShader;
import com.oddlabs.tt.engine.render.shader.ShaderProgram;

/// Renders the dynamic 3D landscape with terrain texturing, normal mapping, and lighting.
final class LandscapeShader extends ShaderProgram implements FogShader, LitShader {

  private interface Uniforms {
    String HEIGHT_MAP = "u_HeightMap";
    String DIFFUSE_MAP = "u_DiffuseMap";
    String NORMAL_MAP = "u_NormalMap";
    String DETAIL_MAP = "u_DetailMap";
    String DETAIL_NORMAL_MAP = "u_DetailNormalMap";
    String WORLD_SIZE = "u_WorldSize";
    String DETAIL_SCALE = "u_DetailScale";
    String DETAIL_ALPHA_SCALE = "u_DetailAlphaScale";
    String SEA_BOTTOM_COLOR_SRGB = "u_SeaBottomColorSrgb";
    String OCEAN_MASK = "u_oceanMask";
    String PERSISTENT_SHADOW_MAP = "u_PersistentShadowMap";
    String SHADOW_INTENSITY = "u_ShadowIntensity";
  }

  private static final String VERTEX_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + """
          layout(location = 0) in vec2 in_Position;
          layout(location = 4) in vec3 in_InstancePatchOffset; // xy = offset, z = wave scale

          uniform float u_WorldSize;
          uniform float u_DetailScale;
          uniform sampler2D u_HeightMap;

          out VS_OUT {
              vec2 texCoord0;
              vec2 texCoordColormap;
              vec2 texCoord1;
              vec2 texCoordCanopy;
              float fogDist;
              vec3 viewPosition;
              float height;
              float waveScale;
              vec3 worldNormal;
          } vs_out;

          void main() {
              vec2 worldPos = in_InstancePatchOffset.xy + in_Position;
              // Add half-texel offset to align vertex-centered heightmap (1 grid unit = 2 meters)
              vec2 uv = (worldPos + 1.0) / u_WorldSize;
              float h = texture(u_HeightMap, uv).r;

              vec4 worldPosition4 = vec4(worldPos.x, worldPos.y, h, 1.0);
              vec4 viewPosition = u_viewMatrix * worldPosition4;
              gl_Position = u_projectionMatrix * viewPosition;

              vs_out.texCoord0 = uv;
              vs_out.texCoordColormap = worldPos / u_WorldSize;
              vs_out.texCoord1 = worldPos * u_DetailScale;
              vec2 windOffset = vec2(
                  0.28 * cos(u_globalTime),
                  0.56 * sin(u_globalTime)
              ) / u_WorldSize;
              vs_out.texCoordCanopy = vs_out.texCoordColormap - windOffset;
              vs_out.fogDist = length(viewPosition.xyz);
              vs_out.viewPosition = viewPosition.xyz;
              vs_out.height = h;
              vs_out.waveScale = in_InstancePatchOffset.z;

              float h_plus_x = textureLodOffset(u_HeightMap, uv, 0.0, ivec2(1, 0)).r;
              float h_minus_x = textureLodOffset(u_HeightMap, uv, 0.0, ivec2(-1, 0)).r;
              float h_plus_y = textureLodOffset(u_HeightMap, uv, 0.0, ivec2(0, 1)).r;
              float h_minus_y = textureLodOffset(u_HeightMap, uv, 0.0, ivec2(0, -1)).r;
              vs_out.worldNormal = normalize(vec3(h_minus_x - h_plus_x, h_minus_y - h_plus_y, 64.0));
          }
          """;

  static final String FRAGMENT_SHADER =
      SHADER_HEADER
          + GLOBAL_STATE_BLOCK
          + FOG_FUNCTION
          + SeaBottomShader.SEABOTTOM_SHADING_FUNCTIONS
          + """
          uniform sampler2D u_DiffuseMap;
          uniform sampler2D u_NormalMap;
          uniform sampler2D u_DetailMap;
          uniform sampler2D u_DetailNormalMap;
          uniform sampler2D u_HeightMap;
          uniform sampler2D u_oceanMask;
          uniform sampler2D u_PersistentShadowMap;
          uniform float u_ShadowIntensity;
          uniform vec3 u_SeaBottomColorSrgb;
          uniform float u_WorldSize;
          uniform float u_DetailAlphaScale;

          in VS_OUT {
              vec2 texCoord0;
              vec2 texCoordColormap;
              vec2 texCoord1;
              vec2 texCoordCanopy;
              float fogDist;
              vec3 viewPosition;
              float height;
              float waveScale;
              vec3 worldNormal;
          } fs_in;

          layout(location = 0) out vec4 out_FragColor;

          void main() {
              vec3 viewDir = normalize(-fs_in.viewPosition);
              vec3 lightDir = normalize((u_viewMatrix * vec4(u_lightDirection.xyz, 0.0)).xyz);

              vec4 diffuseColor = texture(u_DiffuseMap, fs_in.texCoordColormap);

              // Surface roughness metadata baked into diffuse alpha (1.0 = rough, 0.0 = smooth)
              float roughness = diffuseColor.a;

              // Continuous ocean mask determines wave scale, wash, and caustics per fragment
              float waveScale = texture(u_oceanMask, fs_in.texCoordColormap).r;

              // Reconstruct world position and calculate dynamic wetness factor
              vec2 worldPos = fs_in.texCoordColormap * u_WorldSize;
              float waveHeight = waveScale > 0.001 ? getWaveHeight(worldPos) * waveScale : 0.0;
              float u_seaLevel = u_fogParams.w;

              // Sample heightmap texture directly for smooth pixel-accurate shoreline elevation
              // (prevents discrete 2m triangle mesh faceting from stairstepping the water edge)
              float pixelHeight = texture(u_HeightMap, fs_in.texCoord0).r;

              float waterHeight = u_seaLevel + waveHeight;
              float depth = waterHeight - pixelHeight;
              float depthStatic = u_seaLevel - pixelHeight;
              float wetness = smoothstep(0.0, 1.5, depth);

              // Seamless transition to SeaBottom at the world perimeter
              float distToEdgeX = min(fs_in.texCoordColormap.x, 1.0 - fs_in.texCoordColormap.x);
              float distToEdgeY = min(fs_in.texCoordColormap.y, 1.0 - fs_in.texCoordColormap.y);
              float distToEdge = min(distToEdgeX, distToEdgeY);
              float edgeBlend = smoothstep(0.0, 0.04, distToEdge);

              // Scale deep-seabed submergence relative to sea level so all world sizes (256/512/1024)
              // reach 1.0 at z = 0 while shallow beaches remain unblended.
              float submerge = u_seaLevel > 0.0 ? smoothstep(u_seaLevel * 0.55, u_seaLevel * 0.90, depthStatic) : 0.0;

              // Blend colormap diffuse toward sRGB sea bottom color before applying the GL_DECAL detail mix
              // so detail texture stays continuous across the world perimeter.
              vec3 baseSrgb = mix(diffuseColor.rgb, u_SeaBottomColorSrgb, (1.0 - edgeBlend) * submerge);
              vec4 detailColor = vec4(0.0);
              vec4 detailNormSample = vec4(0.5, 0.5, 1.0, 0.0);
              vec3 srgbMixed = baseSrgb;
              if (u_DetailAlphaScale > 0.001) {
                  detailColor = texture(u_DetailMap, fs_in.texCoord1);
                  detailNormSample = texture(u_DetailNormalMap, fs_in.texCoord1);
                  srgbMixed = mix(baseSrgb, detailColor.rgb, detailColor.a * u_DetailAlphaScale);
              }
              diffuseColor.rgb = toLinear(srgbMixed);

              // Calculate base normal for specular highlights from interpolated vertex normal
              vec3 worldNormal = normalize(mix(vec3(0.0, 0.0, 1.0), normalize(fs_in.worldNormal), edgeBlend));

              // Sample baked tangent normal map (Unit 1)
              vec4 bakedNormSample = texture(u_NormalMap, fs_in.texCoordColormap);
              vec3 bakedTangentNorm = bakedNormSample.rgb * 2.0 - vec3(1.0);
              float bakedSpec = bakedNormSample.a;

              vec3 detailTangentNorm = (detailNormSample.rgb - vec3(0.5)) * 2.0;

              if (submerge > 0.001 && u_DetailAlphaScale > 0.001) {
                  diffuseColor.rgb *= mix(1.0, computeSeaBottomDetailMod(detailNormSample), submerge * u_DetailAlphaScale);
              }

              // Tangent normal dampening under water (simulates smooth water-film surface tension)
              float normalDampening = mix(1.0, 0.15, wetness);
              vec2 microPerturb = (bakedTangentNorm.xy * 0.35 + detailTangentNorm.xy * 0.15 * detailColor.a) * normalDampening;
              vec3 perturbedWorldNormal = normalize(worldNormal + vec3(microPerturb, 0.0));
              perturbedWorldNormal = normalize(mix(vec3(0.0, 0.0, 1.0), perturbedWorldNormal, edgeBlend));

              vec3 viewNormal = normalize((u_viewMatrix * vec4(perturbedWorldNormal, 0.0)).xyz);
              vec3 normal = viewNormal;

              // Dynamic specular (Blinn-Phong) & rim lighting
              vec3 halfDir = normalize(lightDir + viewDir);

              // Dry terrain has zero specular; only wet surfaces gain water-film specular highlights
              float drySpecIntensity = 0.0;
              float wetSpecIntensity = 0.05;

              // Specular exponent sharpened by surface smoothness (low roughness)
              float specExponent = mix(128.0, 32.0, roughness);
              specExponent = mix(specExponent, 80.0, wetness);

              float wetSurface = wetness * (1.0 - submerge);
              float specIntensity = mix(drySpecIntensity, wetSpecIntensity, wetSurface);

              // Fresnel reflection (Schlick approximation)
              float fresnelBase = mix(0.04, 0.20, wetness);
              float fresnel = fresnelBase + (1.0 - fresnelBase) * pow(clamp(1.0 - dot(normal, viewDir), 0.0, 1.0), 5.0);
              specIntensity = mix(specIntensity, specIntensity * 2.0, fresnel * (1.0 - roughness));

              float spec = pow(max(dot(normal, halfDir), 0.0), specExponent);
              vec3 specular = specIntensity * spec * vec3(1.0) * edgeBlend;

              // --- Mountain Snow Crystalline Vibrancy ---
              // Snow caps have high albedo (r > 0.7, g > 0.7, b > 0.7) and low roughness (0.05)
              float isSnow = step(0.70, diffuseColor.r) * step(0.70, diffuseColor.g) * step(0.70, diffuseColor.b) * (1.0 - step(0.10, roughness));
              if (isSnow > 0.5 && edgeBlend > 0.5) {
                  // Crystalline micro-specular sparkle on sunward snow slopes
                  float snowSunDot = max(0.0, dot(normal, halfDir));
                  float snowSparkle = pow(snowSunDot, 64.0) * (0.8 + 0.4 * detailNormSample.r);
                  specular += vec3(0.12) * snowSparkle * (1.0 - wetness);

                  // Soft cool-slate ambient shading in recessed mountain crevices
                  float crevice = clamp(1.0 - bakedTangentNorm.z, 0.0, 1.0);
                  vec3 coolSlate = vec3(0.65, 0.72, 0.85);
                  diffuseColor.rgb = mix(diffuseColor.rgb, diffuseColor.rgb * coolSlate, crevice * 0.25);
              }

              // --- Rock & Cliff Tactile Mineral Sheen ---
              // bakedSpec >= 0.25 identifies rock, cliff, and rubble materials.
              // Applies restrained mineral specular highlights, grazing cliff rim sheen, and subtle crevice depth.
              float isRock = smoothstep(0.20, 0.35, bakedSpec) * (1.0 - isSnow) * (1.0 - wetness);
              if (isRock > 0.01) {
                  // Mineral roughness: broad, slightly rough specular facet highlights
                  float rockDot = max(0.0, dot(normal, halfDir));
                  float rockSpecHighlight = pow(rockDot, 28.0) * bakedSpec * 0.10;

                  // Grazing rim light on cliff edges
                  float rockRim = pow(clamp(1.0 - dot(normal, viewDir), 0.0, 1.0), 4.0) * bakedSpec * 0.06;

                  // Subtle crevice depth in deep cracks between rock strata
                  float rockCrevice = clamp(bakedTangentNorm.z, 0.75, 1.0);
                  diffuseColor.rgb *= mix(1.0, rockCrevice, isRock * 0.30);

                  specular += (vec3(rockSpecHighlight) + u_globalAmbient.rgb * rockRim) * isRock * edgeBlend;
              }

              // Terrain lighting is fully baked into the colormap texture (BlendLighting sun highlights
              // and shadowcasting). Avoiding redundant runtime Half-Lambert/ambient modulation preserves
              // the vibrant legacy color aesthetic and prevents faceted heightmap creases.
              // Fade wetness darkening off across deep seabed so luminance matches SeaBottom without a border seam.
              diffuseColor.rgb = mix(diffuseColor.rgb, diffuseColor.rgb * 0.55, wetSurface * edgeBlend);

              // --- Dynamic Shoreline Wash (Soft Seafoam) ---
              // Soft foam tint derived from ambient sky light and sunlight
              vec3 foamColor = mix(u_globalAmbient.rgb, u_sunColor.rgb, 0.35);
              float wash = smoothstep(0.0, 0.25, depth) * (1.0 - smoothstep(0.35, 0.85, depth));
              float washIntensity = wash * 0.30 * waveScale;
              diffuseColor.rgb = mix(diffuseColor.rgb, foamColor, washIntensity);

              // Attenuate diffuse and specular by dynamic swaying tree canopy shadows (Channel R)
              // and stationary structure/rock shadows (Channel G),
              // softly modulated by ambient skylight color (cool atmospheric shadow fill)
              float swayShadow = texture(u_PersistentShadowMap, fs_in.texCoordCanopy).r;
              float staticShadow = texture(u_PersistentShadowMap, fs_in.texCoordColormap).g;
              float shadowAttenuation = clamp(max(swayShadow, staticShadow) * u_ShadowIntensity, 0.0, 0.85) * edgeBlend;
              float shadowFactor = 1.0 - shadowAttenuation;
              vec3 skyHue = u_fogColor.rgb / max(max(u_fogColor.r, u_fogColor.g), max(u_fogColor.b, 0.01));
              vec3 shadowTint = mix(vec3(1.0), skyHue, shadowAttenuation * 0.20);
              diffuseColor.rgb *= shadowFactor * shadowTint;
              specular *= shadowFactor;

              vec3 litColor = diffuseColor.rgb + specular * 1.1;

              // --- Underwater Caustics ---
              if (depth > 0.0 && depthStatic > 0.0 && depthStatic < CAUSTICS_MAX_DEPTH && waveScale > 0.01 && u_waveAmpSteep[0].x > 0.0001) {
                  float caustic = computeUnderwaterCaustics(worldPos);

                  float depthFade = smoothstep(0.0, 1.2, depth) * (1.0 - depthStatic / CAUSTICS_MAX_DEPTH);
                  float causticFactor = caustic * depthFade * (1.0 - roughness * 0.4 * (1.0 - submerge) * edgeBlend) * waveScale;
                  litColor *= (1.0 + causticFactor * 0.35);
              }

              vec3 finalColor = applyFog(litColor, fs_in.fogDist, fs_in.height, gl_FragCoord.xy);
              out_FragColor = vec4(finalColor, 1.0);
          }
          """;

  static final int UNIT_DIFFUSE = 0;
  static final int UNIT_NORMAL = 1;
  static final int UNIT_DETAIL = 2;
  static final int UNIT_HEIGHT_MAP = 3;
  static final int UNIT_DETAIL_NORMAL = 4;
  static final int UNIT_OCEAN_MASK = 5;
  static final int UNIT_PERSISTENT_SHADOW_MAP = 6;

  final int locWorldSize;
  final int locDetailScale;
  final int locDetailAlphaScale;
  final int locSeaBottomColorSrgb;
  final int locShadowIntensity;

  LandscapeShader() {
    super(VERTEX_SHADER, FRAGMENT_SHADER);
    link();
    locWorldSize = getUniformLocation(Uniforms.WORLD_SIZE);
    locDetailScale = getUniformLocation(Uniforms.DETAIL_SCALE);
    locDetailAlphaScale = getUniformLocation(Uniforms.DETAIL_ALPHA_SCALE);
    locSeaBottomColorSrgb = getUniformLocation(Uniforms.SEA_BOTTOM_COLOR_SRGB);
    locShadowIntensity = getUniformLocation(Uniforms.SHADOW_INTENSITY);

    try (var _ = use()) {
      setUniform(getUniformLocation(Uniforms.DIFFUSE_MAP), UNIT_DIFFUSE);
      setUniform(getUniformLocation(Uniforms.NORMAL_MAP), UNIT_NORMAL);
      setUniform(getUniformLocation(Uniforms.DETAIL_MAP), UNIT_DETAIL);
      setUniform(getUniformLocation(Uniforms.HEIGHT_MAP), UNIT_HEIGHT_MAP);
      setUniform(getUniformLocation(Uniforms.DETAIL_NORMAL_MAP), UNIT_DETAIL_NORMAL);
      setUniform(getUniformLocation(Uniforms.OCEAN_MASK), UNIT_OCEAN_MASK);
      setUniform(getUniformLocation(Uniforms.PERSISTENT_SHADOW_MAP), UNIT_PERSISTENT_SHADOW_MAP);
    }
  }
}
