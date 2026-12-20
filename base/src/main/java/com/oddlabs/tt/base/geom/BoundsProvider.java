package com.oddlabs.tt.base.geom;

import java.util.List;

/// Simulation-side provider of fixed per-animation entity bounding boxes. Implemented by render-side SpriteKeys to
/// supply bounds without render dependencies.
public interface BoundsProvider {
  List<FixedBounds> bounds();
}
