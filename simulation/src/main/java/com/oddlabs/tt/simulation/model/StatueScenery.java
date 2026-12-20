package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// World entity that represents a decorative statue or treasure scenery item.
public final class StatueScenery extends SceneryModel {
  private final int treasureIndex;

  public StatueScenery(
      World world,
      float x,
      float y,
      float dir_x,
      float dir_y,
      int treasureIndex,
      List<FixedBounds> bounds,
      boolean occupy,
      @Nullable String name) {
    super(world, x, y, dir_x, dir_y, bounds, occupy, name);
    this.treasureIndex = treasureIndex;
  }

  public int getTreasureIndex() {
    return treasureIndex;
  }
}
