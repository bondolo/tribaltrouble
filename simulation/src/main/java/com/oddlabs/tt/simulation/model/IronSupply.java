package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.World;

/// An iron boulder supply that falls from the sky as a meteor.
public final class IronSupply extends SupplyModel {
  public IronSupply(World world, int grid_x, int grid_y, float x, float y, boolean increase) {
    super(world, SupplyType.IRON, grid_x, grid_y, x, y, increase);
  }

  @Override
  public Supply respawn() {
    return new IronSupply(getWorld(), getGridX(), getGridY(), getPositionX(), getPositionY(), false);
  }
}
