package com.oddlabs.tt.engine.resource;

import com.oddlabs.geometry.gltf.GltfAsset;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.File;
import com.oddlabs.tt.engine.render.SpriteList;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import org.jspecify.annotations.Nullable;

/// Resource descriptor for a glTF 2.0 runtime `.glb` sprite identified by a logical model ID.
public final class SpriteFile extends File<SpriteList> {
  private static final String GEOMETRY_PREFIX = "/geometry/";
  private static final String GLB_EXTENSION = ".glb";
  private static final String LEGACY_BINSPRITE_EXTENSION = ".binsprite";

  /// CPU mesh payload extracted from a runtime `.glb` resource for ray-triangle picking.
  public record CpuMesh(
      short[] indices,
      float[] vertices,
      float[] normals,
      float[] texcoords,
      byte @Nullable [] boneIndices,
      float @Nullable [] boneWeights) {}

  private final String logicalId;
  private final GeometryBounds.ModelBounds modelBounds;
  private final boolean lighting;
  private final boolean modulate_color;
  private final boolean max_alpha;
  private final int mipmap_cutoff;

  public SpriteFile(
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmapCutoff,
      boolean lighting,
      boolean modulateColor) {
    this(logicalId, modelBounds, mipmapCutoff, lighting, modulateColor, false);
  }

  public SpriteFile(
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmapCutoff,
      boolean lighting,
      boolean modulateColor,
      boolean maxAlpha) {
    this(resolveGlbUri(logicalId), logicalId, modelBounds, mipmapCutoff, lighting, modulateColor, maxAlpha);
  }

  /// Creates a descriptor backed directly by an explicit `uri` (used by unit and offscreen GL tests).
  public static SpriteFile forUri(
      URI uri,
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmapCutoff,
      boolean lighting,
      boolean modulateColor,
      boolean maxAlpha) {
    validateLogicalId(logicalId);
    return new SpriteFile(uri, logicalId, modelBounds, mipmapCutoff, lighting, modulateColor, maxAlpha);
  }

  private SpriteFile(
      URI uri,
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmapCutoff,
      boolean lighting,
      boolean modulateColor,
      boolean maxAlpha) {
    super(uri);
    this.logicalId = logicalId;
    this.modelBounds = modelBounds;
    this.lighting = lighting;
    this.modulate_color = modulateColor;
    this.mipmap_cutoff = mipmapCutoff;
    this.max_alpha = maxAlpha;
  }

  private static void validateLogicalId(String logicalId) {
    if (logicalId.isBlank()
        || logicalId.startsWith("/")
        || logicalId.endsWith(LEGACY_BINSPRITE_EXTENSION)
        || logicalId.endsWith(GLB_EXTENSION)) {
      throw new IllegalArgumentException("Expected logical model ID, got: " + logicalId);
    }
  }

  private static URI resolveGlbUri(String logicalId) {
    validateLogicalId(logicalId);
    String path = GEOMETRY_PREFIX + logicalId + GLB_EXTENSION;
    return locate(path)
        .orElseThrow(() ->
            new UncheckedIOException(
                new IOException("Geometry resource not found for '" + logicalId + "' at " + path)));
  }

  public String getLogicalId() {
    return logicalId;
  }

  public GeometryBounds.ModelBounds getModelBounds() {
    return modelBounds;
  }

  /// Decodes raw CPU mesh arrays from the `.glb` resource for ray-triangle picking.
  public CpuMesh loadCpuMesh() {
    try (InputStream in = getURL().openStream()) {
      GltfAsset asset = GltfLoader.read(in, getLocation());
      return new CpuMesh(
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

  @Override
  public SpriteList get() {
    return new SpriteList(this);
  }

  @Override
  public boolean equals(@Nullable Object o) {
    return o instanceof SpriteFile other
        && logicalId.equals(other.logicalId)
        && modelBounds.equals(other.modelBounds)
        && mipmap_cutoff == other.mipmap_cutoff
        && lighting == other.lighting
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

  public boolean hasModulateColor() {
    return modulate_color;
  }

  public boolean hasMaxAlpha() {
    return max_alpha;
  }
}
