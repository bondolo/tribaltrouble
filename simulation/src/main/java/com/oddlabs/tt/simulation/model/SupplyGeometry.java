package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.SpriteBounds;
import java.util.List;

/// Precomputed bounding boxes for supply models loaded from sprite asset headers.
final class SupplyGeometry {
  private static final int SUPPLY_FRAGMENT_COUNT = 5;

  static final List<FixedBounds> ROCK_BOUNDS = loadRockBounds();

  static final List<FixedBounds> IRON_BOUNDS = ROCK_BOUNDS;

  static final List<FixedBounds> CHICKEN_BOUNDS = SpriteBounds.load("/geometry/misc/chicken.binsprite");

  private SupplyGeometry() {}

  private static List<FixedBounds> loadRockBounds() {
    BoundingBox unionRockBox = new BoundingBox();
    for (int i = 1; i <= SUPPLY_FRAGMENT_COUNT; i++) {
      for (FixedBounds box : SpriteBounds.load(String.format("/geometry/misc/rock_%d.binsprite", i))) {
        unionRockBox.expandBounds(box);
      }
    }
    return List.of(unionRockBox.toFixedBounds());
  }
}
