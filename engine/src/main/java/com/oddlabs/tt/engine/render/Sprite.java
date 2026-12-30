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
  private static final int TEXTURE_COUNT = 3;
  private static final String GENERATOR_STRING = "Generator:";
  private static final String MODEL_TEXTURE_PREFIX = "/textures/models/";
  private static final float LEGACY_ALPHA_TEST_VALUE = 0.1f;
  private static final float MASK_ALPHA_RAMP_OFFSET = 0.4f;

  public final @Nullable Texture[][] textures;
  private final int num_triangles;
  private final int num_vertices;
  private final float @Nullable [] clear_color;
  public final boolean alpha;
  private final boolean alpha_blended;
  public final boolean lighted;
  public final boolean culled;
  public final boolean modulate_color;
  private final float alpha_test_value;
  private final boolean[] variant_culled;
  private final boolean[] variant_alpha_blended;
  private final float[] variant_alpha_test_values;

  /// Dummy constructor for creating a simple quad sprite.
  Sprite(int num_vertices, int num_triangles, boolean modulate_color) {
    this.textures = new Texture[0][0];
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.clear_color = new float[] {1f, 1f, 1f, 1f};
    this.alpha = true;
    this.alpha_blended = false;
    this.lighted = false;
    this.culled = false;
    this.modulate_color = modulate_color;
    this.alpha_test_value = modulate_color ? 0.0f : LEGACY_ALPHA_TEST_VALUE;
    this.variant_culled = new boolean[0];
    this.variant_alpha_blended = new boolean[0];
    this.variant_alpha_test_values = new float[0];
  }

  /// Creates a sprite driven directly by glTF 2.0 material variant properties (`alphaMode`, `doubleSided`, and texture
  /// slots mapped onto the 3-slot diffuse/team/normal pipeline).
  Sprite(
      GltfMaterialSpec[] material_specs,
      int num_vertices,
      int num_triangles,
      float @Nullable [] clear_color,
      boolean lighted,
      boolean modulate_color,
      boolean max_alpha,
      int mipmap_cutoff) {
    GltfMaterialSpec primary = material_specs[0];
    this.alpha = primary.alphaMode() != GltfMaterialSpec.AlphaMode.OPAQUE;
    this.alpha_blended = primary.alphaMode() == GltfMaterialSpec.AlphaMode.BLEND;
    this.culled = !modulate_color && !primary.doubleSided();
    this.lighted = lighted;
    this.modulate_color = modulate_color;
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.clear_color = clear_color;
    this.alpha_test_value = computeGltfAlphaTestValue(primary, modulate_color);

    TextureFile.Format color_format = this.alpha ? TextureFile.Format.RGBA : TextureFile.Format.RGB;
    int variantCount = material_specs.length;
    textures = new Texture[variantCount][TEXTURE_COUNT];
    variant_culled = new boolean[variantCount];
    variant_alpha_blended = new boolean[variantCount];
    variant_alpha_test_values = new float[variantCount];
    for (int i = 0; i < variantCount; i++) {
      GltfMaterialSpec spec = material_specs[i];
      variant_culled[i] = !modulate_color && !spec.doubleSided();
      variant_alpha_blended[i] = spec.alphaMode() == GltfMaterialSpec.AlphaMode.BLEND;
      variant_alpha_test_values[i] = computeGltfAlphaTestValue(spec, modulate_color);
      @Nullable Texture[] slots =
          resolveTextureSlots(
              spec.albedoTexture(), spec.teamTexture(), spec.normalTexture(), color_format, mipmap_cutoff, max_alpha);
      System.arraycopy(slots, 0, textures[i], 0, TEXTURE_COUNT);
    }
  }

  /// Creates a sprite from legacy `.binsprite` texture name pairs.
  Sprite(
      String[][] texture_names,
      int num_vertices,
      int num_triangles,
      float @Nullable [] clear_color,
      boolean alpha,
      boolean lighted,
      boolean culled,
      boolean modulate_color,
      boolean max_alpha,
      int mipmap_cutoff) {
    this.culled = culled;
    this.alpha = alpha;
    this.alpha_blended = false;
    this.lighted = lighted;
    this.modulate_color = modulate_color;
    this.num_vertices = num_vertices;
    this.num_triangles = num_triangles;
    this.clear_color = clear_color;
    this.alpha_test_value = modulate_color ? 0.0f : LEGACY_ALPHA_TEST_VALUE;

    TextureFile.Format color_format = alpha ? TextureFile.Format.RGBA : TextureFile.Format.RGB;
    int variantCount = texture_names.length;
    textures = new Texture[variantCount][TEXTURE_COUNT];
    variant_culled = new boolean[variantCount];
    variant_alpha_blended = new boolean[variantCount];
    variant_alpha_test_values = new float[variantCount];
    for (int i = 0; i < variantCount; i++) {
      variant_culled[i] = culled;
      variant_alpha_blended[i] = false;
      variant_alpha_test_values[i] = this.alpha_test_value;
      String albedoName = texture_names[i][0];
      String teamName = texture_names[i].length > TEXTURE_TEAM ? texture_names[i][TEXTURE_TEAM] : null;
      @Nullable Texture[] slots =
          resolveTextureSlots(albedoName, teamName, null, color_format, mipmap_cutoff, max_alpha);
      System.arraycopy(slots, 0, textures[i], 0, TEXTURE_COUNT);
    }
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

  public boolean isAlphaBlended() {
    return alpha_blended;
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
      TextureFile.Format colorFormat,
      int mipmapCutoff,
      boolean maxAlpha) {
    @Nullable Texture[] slots = new Texture[TEXTURE_COUNT];
    if (albedoName.startsWith(GENERATOR_STRING)) {
      String generatorName = albedoName.substring(GENERATOR_STRING.length());
      TextureGenerator generator = TextureGenerator.findNamed(generatorName);
      if (generator == null) {
        throw new IllegalStateException("Unknown texture generator: " + generatorName);
      }
      Texture[] generated = Resources.findResource(generator);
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

  public int getNumTextures() {
    return textures.length;
  }

  public int getNumVertices() {
    return num_vertices;
  }

  public float @Nullable [] getClearColor() {
    return clear_color;
  }
}
