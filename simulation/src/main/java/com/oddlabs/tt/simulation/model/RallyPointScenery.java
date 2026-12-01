package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.World;

/// World entity that represents a static rally point marker scenery item.
public final class RallyPointScenery extends SceneryModel {
  private final Tribe tribe;

  public RallyPointScenery(World world, float x, float y, float dir_x, float dir_y, Tribe tribe, BoundingBox[] bounds) {
    super(world, x, y, dir_x, dir_y, bounds, 0f, false, null);
    this.tribe = tribe;
  }

  public Tribe getTribe() {
    return tribe;
  }
}
