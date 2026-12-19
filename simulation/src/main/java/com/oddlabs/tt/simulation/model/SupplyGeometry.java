package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.SpriteBounds;

/// Precomputed bounding boxes for supply models loaded from sprite asset headers.
final class SupplyGeometry {
  private static final int SUPPLY_FRAGMENT_COUNT = 5;

  static final BoundingBox[] ROCK_BOUNDS = loadRockBounds();

  static final BoundingBox[] IRON_BOUNDS = ROCK_BOUNDS;

  static final BoundingBox[] CHICKEN_BOUNDS = SpriteBounds.load("/geometry/misc/chicken.binsprite");

  private SupplyGeometry() {}

  private static BoundingBox[] loadRockBounds() {
    BoundingBox unionRockBox = new BoundingBox();
    for (int i = 1; i <= SUPPLY_FRAGMENT_COUNT; i++) {
      for (BoundingBox box : SpriteBounds.load(String.format("/geometry/misc/rock_%d.binsprite", i))) {
        unionRockBox.expandBounds(box);
      }
    }
    return new BoundingBox[] {unionRockBox};
  }
}
