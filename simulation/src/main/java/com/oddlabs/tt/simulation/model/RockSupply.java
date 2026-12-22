package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.World;

/// A rock boulder supply that erupts from the ground.
public final class RockSupply extends SupplyModel {
  public RockSupply(World world, int grid_x, int grid_y, float x, float y, boolean increase) {
    super(world, SupplyType.ROCK, grid_x, grid_y, x, y, increase);
  }

  @Override
  public Supply respawn() {
    return new RockSupply(getWorld(), getGridX(), getGridY(), getPositionX(), getPositionY(), false);
  }
}
