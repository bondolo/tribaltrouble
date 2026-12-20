package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;

/// World entity that represents a static rally point marker scenery item.
public final class RallyPointScenery extends SceneryModel {
  private final Tribe tribe;

  public RallyPointScenery(
      World world, float x, float y, float dir_x, float dir_y, Tribe tribe, List<FixedBounds> bounds) {
    super(world, x, y, dir_x, dir_y, bounds, false, null);
    this.tribe = tribe;
  }

  public Tribe getTribe() {
    return tribe;
  }
}
