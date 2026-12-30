package com.oddlabs.tt.engine.resource;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.engine.render.RenderConfig;

/// Factory resolving per-model {@link GeometryBounds.ModelBounds} once when creating {@link SpriteFile} descriptors.
public final class SpriteFileFactory {
  private final GeometryBounds geometryBounds;

  public SpriteFileFactory(GeometryBounds geometryBounds) {
    this.geometryBounds = geometryBounds;
  }

  /// Creates a standard lit sprite descriptor with no mipmap cutoff or color modulation.
  public SpriteFile standard(String logicalId) {
    return standard(logicalId, RenderConfig.NO_MIPMAP_CUTOFF);
  }

  /// Creates a standard lit sprite descriptor with an explicit mipmap cutoff.
  public SpriteFile standard(String logicalId, int mipmapCutoff) {
    return create(logicalId, mipmapCutoff, true, false, false);
  }

  /// Creates an unlit foliage sprite descriptor preserving peak alpha coverage across mipmaps.
  public SpriteFile unlitFoliage(String logicalId, int mipmapCutoff) {
    return create(logicalId, mipmapCutoff, false, false, true);
  }

  private SpriteFile create(
      String logicalId, int mipmapCutoff, boolean lighting, boolean modulateColor, boolean maxAlpha) {
    return new SpriteFile(logicalId, geometryBounds.model(logicalId), mipmapCutoff, lighting, modulateColor, maxAlpha);
  }
}
