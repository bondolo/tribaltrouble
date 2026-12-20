package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.World;

/// An iron boulder supply that falls from the sky as a meteor.
public final class IronSupply extends SupplyModel {
  private static final int INITIAL_SUPPLIES = 10;

  public IronSupply(World world, int grid_x, int grid_y, float x, float y, boolean increase) {
    super(
        world,
        grid_x,
        grid_y,
        x,
        y,
        INITIAL_SUPPLIES,
        increase,
        world.getSimulationData().supplyGeometry().ironBounds());
  }

  @Override
  public SupplyType getSupplyType() {
    return SupplyType.IRON;
  }

  @Override
  public Supply respawn() {
    return new IronSupply(getWorld(), getGridX(), getGridY(), getPositionX(), getPositionY(), false);
  }
}
