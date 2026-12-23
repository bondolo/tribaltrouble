package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.Texture;
import com.oddlabs.util.Color;

/// Narrow view of sky color and animated cloud-layer state consumed by {@link Water} reflections.
public interface SkyReflection {
  Color.Linear skyColor();

  float innerCloudOffsetX();

  float innerCloudOffsetY();

  float outerCloudOffsetX();

  float outerCloudOffsetY();

  Texture innerCloudTexture();

  Texture outerCloudTexture();
}
