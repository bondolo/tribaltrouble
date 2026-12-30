package com.oddlabs.tt.engine.resource;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.engine.render.RenderConfig;

/// Factory resolving per-model {@link GeometryBounds.ModelBounds} once when creating {@link SpriteFile} descriptors.
public final class SpriteFileFactory {
  private final GeometryBounds geometryBounds;

  public SpriteFileFactory(GeometryBounds geometryBounds) {
    this.geometryBounds = geometryBounds;
  }

  /// Creates a standard lit, culled, alpha-enabled sprite descriptor with no mipmap cutoff or color modulation.
  public SpriteFile standard(String logicalId) {
    return create(logicalId, RenderConfig.NO_MIPMAP_CUTOFF, true, true, true, false);
  }

  public SpriteFile create(
      String logicalId, int mipmapCutoff, boolean lighting, boolean cullface, boolean alpha, boolean modulateColor) {
    return create(logicalId, mipmapCutoff, lighting, cullface, alpha, modulateColor, false);
  }

  public SpriteFile create(
      String logicalId,
      int mipmapCutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulateColor,
      boolean maxAlpha) {
    return create(
        logicalId,
        mipmapCutoff,
        lighting,
        cullface,
        alpha,
        modulateColor,
        maxAlpha,
        GeometryFormatPreference.fromSystemProperty());
  }

  public SpriteFile create(
      String logicalId,
      int mipmapCutoff,
      boolean lighting,
      boolean cullface,
      boolean alpha,
      boolean modulateColor,
      boolean maxAlpha,
      GeometryFormatPreference preference) {
    return new SpriteFile(
        logicalId,
        geometryBounds.model(logicalId),
        mipmapCutoff,
        lighting,
        cullface,
        alpha,
        modulateColor,
        maxAlpha,
        preference);
  }
}
