package com.oddlabs.tt.engine.resource;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.File;
import com.oddlabs.tt.engine.render.SpriteList;
import org.jspecify.annotations.Nullable;

/// Resource descriptor for a sprite identified by a format-independent logical model ID.
public final class SpriteFile extends File<SpriteList> {
  private static final String GEOMETRY_PREFIX = "/geometry/";
  private static final String SPRITE_SUFFIX = ".binsprite";

  private final String logicalId;
  private final GeometryBounds.ModelBounds modelBounds;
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
    this(logicalId, modelBounds, mipmap_cutoff, lighting, cullface, alpha, modulate_color, false);
  }

  public SpriteFile(
      String logicalId,
      GeometryBounds.ModelBounds modelBounds,
      int mipmap_cutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulate_color,
      boolean max_alpha) {
    super(toResourcePath(logicalId));
    this.logicalId = logicalId;
    this.modelBounds = modelBounds;
    this.lighting = lighting;
    this.cullface = cullface;
    this.alpha = alpha;
    this.modulate_color = modulate_color;
    this.mipmap_cutoff = mipmap_cutoff;
    this.max_alpha = max_alpha;
  }

  private static String toResourcePath(String logicalId) {
    if (logicalId.isBlank() || logicalId.startsWith("/") || logicalId.endsWith(SPRITE_SUFFIX)) {
      throw new IllegalArgumentException("Expected logical model ID, got: " + logicalId);
    }
    return GEOMETRY_PREFIX + logicalId + SPRITE_SUFFIX;
  }

  public String getLogicalId() {
    return logicalId;
  }

  public GeometryBounds.ModelBounds getModelBounds() {
    return modelBounds;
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
