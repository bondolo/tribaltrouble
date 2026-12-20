package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import java.util.List;

/// Asset-backed bounding boxes for supply models loaded from `geometry-bounds.json`.
final class SupplyGeometry {
  private static final int SUPPLY_FRAGMENT_COUNT = 5;

  private final List<FixedBounds> rockBounds;
  private final List<FixedBounds> ironBounds;
  private final List<FixedBounds> chickenBounds;

  SupplyGeometry(GeometryBounds geometry) {
    this.rockBounds = loadRockBounds(geometry);
    this.ironBounds = this.rockBounds;
    this.chickenBounds = geometry.bounds("misc/chicken");
  }

  List<FixedBounds> rockBounds() {
    return rockBounds;
  }

  List<FixedBounds> ironBounds() {
    return ironBounds;
  }

  List<FixedBounds> chickenBounds() {
    return chickenBounds;
  }

  private static List<FixedBounds> loadRockBounds(GeometryBounds geometry) {
    BoundingBox unionRockBox = new BoundingBox();
    for (int i = 1; i <= SUPPLY_FRAGMENT_COUNT; i++) {
      for (FixedBounds box : geometry.bounds("misc/rock_" + i)) {
        unionRockBox.expandBounds(box);
      }
    }
    return List.of(unionRockBox.toFixedBounds());
  }
}
