package com.oddlabs.tt.engine.render;

import com.oddlabs.geometry.gltf.GltfMaterialSpec;
import com.oddlabs.tt.engine.resource.Resources;
import com.oddlabs.tt.engine.resource.TextureFile;
import com.oddlabs.tt.engine.resource.TextureGenerator;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Represents a single 3D animated sprite, including its textures, vertex data, and glTF material variant properties.
public final class Sprite {
  public static final int TEXTURE_NORMAL = 0;
  public static final int TEXTURE_TEAM = 1;
  public static final int TEXTURE_BUMP = 2;
  public static final int TEXTURE_EMISSIVE = 3;
  private static final int TEXTURE_COUNT = 4;
  private static final String GENERATOR_STRING = "Generator:";
  private static final String MODEL_TEXTURE_PREFIX = "/textures/models/";
  private static final float LEGACY_ALPHA_TEST_VALUE = 0.1f;
  private static final float MASK_ALPHA_RAMP_OFFSET = 0.4f;

  public final @Nullable Texture[][] textures;
  private final int num_triangles;
  private final int num_vertices;
  private final boolean alpha_blended;
  public final boolean lighted;
  private final boolean culled;
  public final boolean modulate_color;
  private final float alpha_test_value;
  private final float emissive_strength;
  private final boolean[] variant_culled;
  private final boolean[] variant_alpha_blended;
  private final float[] variant_alpha_test_values;
  private final float[] variant_emissive_strength;

  /// Dummy constructor for creating a simple quad sprite.
  Sprite(int num_vertices, int num_triangles, boolean modulate_color) {
    this.textures = new Texture[0][0];
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.alpha_blended = false;
    this.lighted = false;
    this.culled = false;
    this.modulate_color = modulate_color;
    this.alpha_test_value = modulate_color ? 0.0f : LEGACY_ALPHA_TEST_VALUE;
    this.emissive_strength = 1.0f;
    this.variant_culled = new boolean[0];
    this.variant_alpha_blended = new boolean[0];
    this.variant_alpha_test_values = new float[0];
    this.variant_emissive_strength = new float[0];
  }

  /// Creates a sprite driven directly by glTF 2.0 material variant properties (`alphaMode`, `doubleSided`, and texture
  /// slots mapped onto the 4-slot diffuse/team/normal/emissive pipeline).
  Sprite(
      GltfMaterialSpec[] material_specs,
      int num_vertices,
      int num_triangles,
      boolean lighted,
      boolean modulate_color,
      boolean max_alpha,
      int mipmap_cutoff) {
    if (material_specs.length == 0) {
      throw new IllegalArgumentException("Sprite requires at least one glTF material");
    }
    var primary = material_specs[0];
    this.alpha_blended = primary.alphaMode() == GltfMaterialSpec.AlphaMode.BLEND;
    this.culled = !modulate_color && !primary.doubleSided();
    this.lighted = lighted;
    this.modulate_color = modulate_color;
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.alpha_test_value = computeGltfAlphaTestValue(primary, modulate_color);
    this.emissive_strength = primary.emissiveStrength();

    int variantCount = material_specs.length;
    textures = new Texture[variantCount][TEXTURE_COUNT];
    variant_culled = new boolean[variantCount];
    variant_alpha_blended = new boolean[variantCount];
    variant_alpha_test_values = new float[variantCount];
    variant_emissive_strength = new float[variantCount];
    for (int i = 0; i < variantCount; i++) {
      var spec = material_specs[i];
      var color_format = colorFormatFor(spec);
      variant_culled[i] = !modulate_color && !spec.doubleSided();
      variant_alpha_blended[i] = spec.alphaMode() == GltfMaterialSpec.AlphaMode.BLEND;
      variant_alpha_test_values[i] = computeGltfAlphaTestValue(spec, modulate_color);
      variant_emissive_strength[i] = spec.emissiveStrength();
      var slots =
          resolveTextureSlots(
              spec.albedoTexture(),
              spec.teamTexture(),
              spec.normalTexture(),
              spec.emissiveTexture(),
              color_format,
              mipmap_cutoff,
              max_alpha);
      System.arraycopy(slots, 0, textures[i], 0, TEXTURE_COUNT);
    }
  }

  /// Creates an untextured static mesh sprite for externally supplied textures.
  Sprite(int num_vertices, int num_triangles, boolean lighted, boolean culled) {
    this.culled = culled;
    this.alpha_blended = false;
    this.lighted = lighted;
    this.modulate_color = false;
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.alpha_test_value = LEGACY_ALPHA_TEST_VALUE;
    this.emissive_strength = 1.0f;
    this.textures = new Texture[0][TEXTURE_COUNT];
    this.variant_culled = new boolean[0];
    this.variant_alpha_blended = new boolean[0];
    this.variant_alpha_test_values = new float[0];
    this.variant_emissive_strength = new float[0];
  }

  static TextureFile.Format colorFormatFor(GltfMaterialSpec spec) {
    return spec.alphaMode() != GltfMaterialSpec.AlphaMode.OPAQUE ? TextureFile.Format.RGBA : TextureFile.Format.RGB;
  }

  static float computeGltfAlphaTestValue(GltfMaterialSpec spec, boolean modulateColor) {
    if (modulateColor) {
      return 0.0f;
    }
    return switch (spec.alphaMode()) {
      case MASK -> Math.max(0.0f, spec.alphaCutoff() - MASK_ALPHA_RAMP_OFFSET);
      case OPAQUE, BLEND -> 0.0f;
    };
  }

  public boolean modulateColor() {
    return modulate_color;
  }

  public boolean isAlphaBlended(int texIndex) {
    return (texIndex >= 0 && texIndex < variant_alpha_blended.length) ? variant_alpha_blended[texIndex] : alpha_blended;
  }

  public boolean isCulled(int texIndex) {
    return (texIndex >= 0 && texIndex < variant_culled.length) ? variant_culled[texIndex] : culled;
  }

  public float getAlphaTestValue() {
    return alpha_test_value;
  }

  public float getAlphaTestValue(int texIndex) {
    return texIndex >= 0 && texIndex < variant_alpha_test_values.length
        ? variant_alpha_test_values[texIndex]
        : alpha_test_value;
  }

  public float getEmissiveStrength() {
    return emissive_strength;
  }

  public float getEmissiveStrength(int texIndex) {
    return texIndex >= 0 && texIndex < variant_emissive_strength.length
        ? variant_emissive_strength[texIndex]
        : emissive_strength;
  }

  public int getTriangleCount() {
    return num_triangles;
  }

  private static boolean shouldClampEdges(String textureName) {
    String lowerName = textureName.toLowerCase(Locale.ROOT);
    return lowerName.contains("leaf")
        || lowerName.contains("plant")
        || lowerName.contains("crown")
        || lowerName.contains("branch")
        || lowerName.contains("foliage")
        || lowerName.contains("bush");
  }

  private static Texture loadSingleTexture(
      String textureName, TextureFile.Format format, int mipmapCutoff, boolean maxAlpha, boolean isData) {
    boolean clampEdges = shouldClampEdges(textureName);
    return Resources.findResource(
        TextureFile.forModel(MODEL_TEXTURE_PREFIX + textureName, format, clampEdges, mipmapCutoff, maxAlpha, isData));
  }

  private static @Nullable Texture[] resolveTextureSlots(
      String albedoName,
      @Nullable String teamName,
      @Nullable String explicitNormalName,
      @Nullable String explicitEmissiveName,
      TextureFile.Format colorFormat,
      int mipmapCutoff,
      boolean maxAlpha) {
    var slots = new @Nullable Texture[TEXTURE_COUNT];
    if (albedoName.startsWith(GENERATOR_STRING)) {
      var generatorName = albedoName.substring(GENERATOR_STRING.length());
      var generator = TextureGenerator.findNamed(generatorName);
      if (generator == null) {
        throw new IllegalStateException("Unknown texture generator: " + generatorName);
      }
      var generated = Resources.findResource(generator);
      slots[TEXTURE_NORMAL] = generated[0];
      if (generated.length > 1) {
        slots[TEXTURE_BUMP] = generated[1];
      }
      if (teamName != null) {
        slots[TEXTURE_TEAM] = loadSingleTexture(teamName, TextureFile.Format.RGB, mipmapCutoff, maxAlpha, true);
      }
      return slots;
    }

    String lowerName = albedoName.toLowerCase(Locale.ROOT);
    boolean clampEdges = shouldClampEdges(albedoName);
    boolean isData =
        lowerName.contains("normal")
            || lowerName.contains("bump")
            || lowerName.contains("mica")
            || lowerName.contains("team");
    slots[TEXTURE_NORMAL] =
        Resources.findResource(
            TextureFile.forModel(
                MODEL_TEXTURE_PREFIX + albedoName, colorFormat, clampEdges, mipmapCutoff, maxAlpha, isData));

    if (teamName != null) {
      slots[TEXTURE_TEAM] = loadSingleTexture(teamName, TextureFile.Format.RGB, mipmapCutoff, maxAlpha, true);
    }

    String bumpLocation = resolveOptionalMapLocation(explicitNormalName, albedoName + "_normal", albedoName + "_bump");
    if (bumpLocation != null) {
      slots[TEXTURE_BUMP] =
          Resources.findResource(
              TextureFile.forModel(bumpLocation, TextureFile.Format.RGBA, clampEdges, mipmapCutoff, false, true));
    }

    String emissiveLocation = resolveOptionalMapLocation(explicitEmissiveName, albedoName + "_emissive", null);
    if (emissiveLocation != null) {
      slots[TEXTURE_EMISSIVE] =
          Resources.findResource(
              TextureFile.forModel(emissiveLocation, TextureFile.Format.RGB, clampEdges, mipmapCutoff, false, false));
    }

    return slots;
  }

  private static @Nullable String resolveOptionalMapLocation(
      @Nullable String explicitStem, String autoStem, @Nullable String fallbackAutoStem) {
    if (explicitStem != null) {
      String explicitPath = MODEL_TEXTURE_PREFIX + explicitStem;
      if (TextureFile.exists(explicitPath)) {
        return explicitPath;
      }
    }
    String autoPath = MODEL_TEXTURE_PREFIX + autoStem;
    if (TextureFile.exists(autoPath)) {
      return autoPath;
    }
    if (fallbackAutoStem != null) {
      String fallbackPath = MODEL_TEXTURE_PREFIX + fallbackAutoStem;
      if (TextureFile.exists(fallbackPath)) {
        return fallbackPath;
      }
    }
    return null;
  }

  public boolean hasTeamDecal() {
    return hasTeamDecal(0);
  }

  public boolean hasTeamDecal(int texIndex) {
    return texIndex >= 0
        && textures.length > texIndex
        && textures[texIndex].length > TEXTURE_TEAM
        && textures[texIndex][TEXTURE_TEAM] != null;
  }

  public boolean hasBumpMap(int tex_index) {
    return textures.length > tex_index
        && textures[tex_index].length > TEXTURE_BUMP
        && textures[tex_index][TEXTURE_BUMP] != null;
  }

  public boolean hasEmissiveMap(int texIndex) {
    return texIndex >= 0
        && textures.length > texIndex
        && textures[texIndex].length > TEXTURE_EMISSIVE
        && textures[texIndex][TEXTURE_EMISSIVE] != null;
  }

  public int getNumTextures() {
    return textures.length;
  }

  public int getNumVertices() {
    return num_vertices;
  }
}
