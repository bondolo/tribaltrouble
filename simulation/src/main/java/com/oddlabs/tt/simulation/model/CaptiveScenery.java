package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// World entity that represents a captive unit scenery item.
public final class CaptiveScenery extends SceneryModel {
  private final Tribe tribe;
  private final UnitType unitType;

  public CaptiveScenery(
      World world,
      float x,
      float y,
      float dir_x,
      float dir_y,
      Tribe tribe,
      UnitType unitType,
      List<FixedBounds> bounds,
      boolean occupy,
      @Nullable String name) {
    super(world, x, y, dir_x, dir_y, bounds, occupy, name);
    this.tribe = tribe;
    this.unitType = unitType;
  }

  public Tribe getTribe() {
    return tribe;
  }

  public UnitType getUnitType() {
    return unitType;
  }
}
