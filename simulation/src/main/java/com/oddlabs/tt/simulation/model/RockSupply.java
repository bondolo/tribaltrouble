package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.World;

/// A rock boulder supply that erupts from the ground.
public final class RockSupply extends SupplyModel {
  private static final int INITIAL_SUPPLIES = 10;

  public RockSupply(World world, int grid_x, int grid_y, float x, float y, boolean increase) {
    super(
        world,
        grid_x,
        grid_y,
        x,
        y,
        INITIAL_SUPPLIES,
        increase,
        world.getSimulationData().supplyGeometry().rockBounds());
  }

  @Override
  public SupplyType getSupplyType() {
    return SupplyType.ROCK;
  }

  @Override
  public Supply respawn() {
    return new RockSupply(getWorld(), getGridX(), getGridY(), getPositionX(), getPositionY(), false);
  }
}
