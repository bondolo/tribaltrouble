package com.oddlabs.tt.engine.resource;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.gltf.GltfAsset;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.File;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/// Resource descriptor for a sprite identified by a format-independent logical model ID.
public final class SpriteFile extends File<SpriteList> {
  private static final String GEOMETRY_PREFIX = "/geometry/";
  public static final int BONES_PER_VERTEX = 4;

  /// Format-independent CPU mesh payload extracted from either a `.glb` or `.binsprite` resource.
  public record CpuMesh(
      short[] indices,
      float[] vertices,
      float[] normals,
      float[] texcoords,
      byte @Nullable [] boneIndices,
      float @Nullable [] boneWeights) {}

  /// Deserialized legacy `.binsprite` payload (`SpriteInfo`, `AnimationInfo[]`, and optional `SkeletonData`).
  public record LegacyBinSprite(SpriteInfo spriteInfo, AnimationInfo[] animations, @Nullable SkeletonData skeleton) {}

  private record ResolvedGeometry(URI uri, GeometryFormat format, boolean alternateAvailable) {}

  private final String logicalId;
  private final GeometryBounds.ModelBounds modelBounds;
  private final GeometryFormat format;
  private final boolean alternateAvailable;
  private final boolean lighting;
  private final boolean cullface;
  private final boolean alpha;
  private final boolean modulate_color;
  private final boolean max_alpha;
  private final int mipmap_cutoff;

  public SpriteFile(
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmap_cutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulate_color) {
    this(
        logicalId,
        modelBounds,
        mipmap_cutoff,
        lighting,
        cullface,
        alpha,
        modulate_color,
        false,
        GeometryFormatPreference.fromSystemProperty());
  }

  SpriteFile(
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmap_cutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulate_color,
      boolean max_alpha,
      GeometryFormatPreference preference) {
    this(
        resolveGeometry(logicalId, preference),
        logicalId,
        modelBounds,
        mipmap_cutoff,
        lighting,
        cullface,
        alpha,
        modulate_color,
        max_alpha);
  }

  private SpriteFile(
      ResolvedGeometry resolved,
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmap_cutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulate_color,
      boolean max_alpha) {
    this(
        resolved.uri(),
        resolved.format(),
        resolved.alternateAvailable(),
        logicalId,
        modelBounds,
        mipmap_cutoff,
        lighting,
        cullface,
        alpha,
        modulate_color,
        max_alpha);
  }

  /// Creates a descriptor backed directly by an explicit `uri` and `format` (used by unit and offscreen GL tests).
  public static SpriteFile forUri(
      URI uri,
      GeometryFormat format,
      boolean alternateAvailable,
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmapCutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulateColor,
      boolean maxAlpha) {
    validateLogicalId(logicalId);
    return new SpriteFile(
        uri,
        format,
        alternateAvailable,
        logicalId,
        modelBounds,
        mipmapCutoff,
        lighting,
        cullface,
        alpha,
        modulateColor,
        maxAlpha);
  }

  private SpriteFile(
      URI uri,
      GeometryFormat format,
      boolean alternateAvailable,
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmap_cutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulate_color,
      boolean max_alpha) {
    super(uri);
    this.logicalId = logicalId;
    this.modelBounds = modelBounds;
    this.format = format;
    this.alternateAvailable = alternateAvailable;
    this.lighting = lighting;
    this.cullface = cullface;
    this.alpha = alpha;
    this.modulate_color = modulate_color;
    this.mipmap_cutoff = mipmap_cutoff;
    this.max_alpha = max_alpha;
  }

  private static void validateLogicalId(String logicalId) {
    if (logicalId.isBlank()
        || logicalId.startsWith("/")
        || logicalId.endsWith(GeometryFormat.BINSPRITE.extension())
        || logicalId.endsWith(GeometryFormat.GLB.extension())) {
      throw new IllegalArgumentException("Expected logical model ID, got: " + logicalId);
    }
  }

  private static ResolvedGeometry resolveGeometry(String logicalId, GeometryFormatPreference preference) {
    validateLogicalId(logicalId);
    GeometryFormat preferred = preference.preferred();
    GeometryFormat fallback = preference.fallback();
    String preferredPath = GEOMETRY_PREFIX + logicalId + preferred.extension();
    String fallbackPath = GEOMETRY_PREFIX + logicalId + fallback.extension();
    Optional<URI> preferredUri = locate(preferredPath);
    Optional<URI> fallbackUri = locate(fallbackPath);
    if (preferredUri.isPresent()) {
      return new ResolvedGeometry(preferredUri.get(), preferred, fallbackUri.isPresent());
    }
    if (fallbackUri.isPresent()) {
      return new ResolvedGeometry(fallbackUri.get(), fallback, false);
    }
    throw new UncheckedIOException(
        new IOException(
            "Geometry resource not found for '"
                + logicalId
                + "' (tried "
                + preferredPath
                + " and "
                + fallbackPath
                + ")"));
  }

  public String getLogicalId() {
    return logicalId;
  }

  public GeometryBounds.ModelBounds getModelBounds() {
    return modelBounds;
  }

  public GeometryFormat getFormat() {
    return format;
  }

  public boolean hasAlternateFormat() {
    return alternateAvailable;
  }

  /// Flattens legacy jagged `byte[vertex][]` bone-index tables into a dense 4-influence `byte[vertexCount * 4]` array.
  public static byte[] flattenBoneIndices(byte @Nullable [][] skinNames, int vertexCount) {
    byte[] flat = new byte[vertexCount * BONES_PER_VERTEX];
    if (skinNames == null) {
      return flat;
    }
    int limit = Math.min(vertexCount, skinNames.length);
    for (int v = 0; v < limit; v++) {
      byte[] bones = skinNames[v];
      if (bones == null) {
        continue;
      }
      int count = Math.min(BONES_PER_VERTEX, bones.length);
      int base = v * BONES_PER_VERTEX;
      for (int i = 0; i < count; i++) {
        flat[base + i] = bones[i];
      }
    }
    return flat;
  }

  /// Flattens legacy jagged `float[vertex][]` bone-weight tables into a dense 4-influence `float[vertexCount * 4]`
  /// array.
  public static float[] flattenBoneWeights(float @Nullable [][] skinWeights, int vertexCount) {
    float[] flat = new float[vertexCount * BONES_PER_VERTEX];
    if (skinWeights == null) {
      return flat;
    }
    int limit = Math.min(vertexCount, skinWeights.length);
    for (int v = 0; v < limit; v++) {
      float[] weights = skinWeights[v];
      if (weights == null) {
        continue;
      }
      int count = Math.min(BONES_PER_VERTEX, weights.length);
      int base = v * BONES_PER_VERTEX;
      for (int i = 0; i < count; i++) {
        flat[base + i] = weights[i];
      }
    }
    return flat;
  }

  /// Deserializes the legacy `.binsprite` Java object-stream payload for this resource.
  public LegacyBinSprite readLegacyBinSprite() {
    Object[] payload = Utils.loadObject(Object[].class, getURL());
    SpriteInfo info = payload[0] instanceof SpriteInfo[] arr ? arr[0] : (SpriteInfo) payload[0];
    AnimationInfo[] animations = (AnimationInfo[]) payload[1];
    SkeletonData skeleton = payload.length > 2 && payload[2] instanceof SkeletonData sd ? sd : null;
    return new LegacyBinSprite(info, animations, skeleton);
  }

  /// Decodes raw CPU mesh arrays from the resolved `.glb` or `.binsprite` resource for ray-triangle picking.
  public CpuMesh loadCpuMesh() {
    return switch (format) {
      case GLB -> {
        try (InputStream in = getURL().openStream()) {
          GltfAsset asset = GltfLoader.read(in, getLocation());
          yield new CpuMesh(
              asset.indices(),
              asset.vertices(),
              asset.normals(),
              asset.texCoords(),
              asset.isSkeletal() ? asset.boneIndices() : null,
              asset.isSkeletal() ? asset.boneWeights() : null);
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
      case BINSPRITE -> {
        LegacyBinSprite legacy = readLegacyBinSprite();
        SpriteInfo info = legacy.spriteInfo();
        boolean hasSkeleton = legacy.skeleton() != null;
        int vertexCount = info.getVertices().length / 3;
        yield new CpuMesh(
            info.getIndices(),
            info.getVertices(),
            info.getNormals(),
            info.getTexCoords(),
            hasSkeleton ? flattenBoneIndices(info.getSkinNames(), vertexCount) : null,
            hasSkeleton ? flattenBoneWeights(info.getSkinWeights(), vertexCount) : null);
      }
    };
  }

  @Override
  public SpriteList get() {
    return new SpriteList(this);
  }

  @Override
  public boolean equals(@Nullable Object o) {
    return o instanceof SpriteFile other
        && logicalId.equals(other.logicalId)
        && format == other.format
        && modelBounds.equals(other.modelBounds)
        && mipmap_cutoff == other.mipmap_cutoff
        && lighting == other.lighting
        && cullface == other.cullface
        && alpha == other.alpha
        && modulate_color == other.modulate_color
        && max_alpha == other.max_alpha
        && super.equals(o);
  }

  public String getLocation() {
    return getURL().toString();
  }

  public int getMipmapCutoff() {
    return mipmap_cutoff;
  }

  public boolean isLighted() {
    return lighting;
  }

  public boolean isCulled() {
    return cullface;
  }

  public boolean hasAlpha() {
    return alpha;
  }

  public boolean hasModulateColor() {
    return modulate_color;
  }

  public boolean hasMaxAlpha() {
    return max_alpha;
  }
}
