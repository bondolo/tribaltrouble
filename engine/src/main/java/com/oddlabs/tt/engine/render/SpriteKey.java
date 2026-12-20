package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.base.geom.BoundsProvider;
import com.oddlabs.tt.base.geom.FixedBounds;
import java.util.List;

/// Render queue key identifying a sprite list and its fixed local bounds.
public record SpriteKey(int key, List<FixedBounds> bounds) implements RenderQueueKey, BoundsProvider {
  public SpriteKey {
    bounds = List.copyOf(bounds);
  }
}
