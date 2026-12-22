package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.pathfinder.Occupant;
import com.oddlabs.tt.simulation.pathfinder.Region;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import java.util.List;

/// Base class for non-tree harvestable resources in the world such as rocks and iron.
public abstract sealed class SupplyModel extends Model implements Supply, Target
    permits IronSupply, RubberSupply, RockSupply {
  private final SupplyType supplyType;
  private final List<FixedBounds> localBounds;
  private final SimulationRules.SupplyRules supplyRules;

  private int grid_x;
  private int grid_y;

  private int num_supplies;
  private int hit_counter = 0;

  SupplyModel(World world, SupplyType supplyType, int grid_x, int grid_y, float x, float y, boolean increase_count) {
    super(world);
    this.supplyType = supplyType;
    this.localBounds = world.getSupplyBounds(supplyType);
    this.supplyRules = world.getRules().supplies();
    this.grid_x = grid_x;
    this.grid_y = grid_y;
    this.num_supplies = supplyRules.initialCount(supplyType);
    super.setPosition(x, y); // Set raw coordinates without triggering height lookup yet
    world.registerTarget(this);
    UnitGrid unit_grid = world.getUnitGrid();
    unit_grid.occupyGrid(grid_x, grid_y, this);
    Region region = unit_grid.getRegion(grid_x, grid_y);
    region.registerSupply(this);
    register();
    if (increase_count) world.getSupplyManager(supplyType).newSupply();
  }

  @Override
  public final SupplyType getSupplyType() {
    return supplyType;
  }

  @Override
  public final boolean isEmpty() {
    return num_supplies == 0;
  }

  @Override
  public boolean hit() {
    hit_counter++;
    if (hit_counter == supplyRules.hitsPerHarvest()) {
      hit_counter = 0;
      decreaseSupply();
      return true;
    } else return false;
  }

  @Override
  public final boolean isDead() {
    return isEmpty();
  }

  private void decreaseSupply() {
    num_supplies--;
    if (isEmpty()) {
      UnitGrid unit_grid = getWorld().getUnitGrid();
      unit_grid.freeGrid(grid_x, grid_y, this);
      getWorld().unregisterTarget(this);
      Region region = unit_grid.getRegion(grid_x, grid_y);
      region.unregisterSupply(this);
      remove();
      getWorld().getSupplyManager(getSupplyType()).emptySupply(this);
    }
  }

  @Override
  public final float getSize() {
    return 2.0f;
  }

  @Override
  public final int getGridX() {
    return grid_x;
  }

  @Override
  public final int getGridY() {
    return grid_y;
  }

  public void setGridPosition(int grid_x, int grid_y) {
    assert !isDead();
    this.grid_x = grid_x;
    this.grid_y = grid_y;
  }

  @Override
  protected List<FixedBounds> getLocalBounds() {
    return localBounds;
  }

  @Override
  public int getPenalty() {
    return Occupant.STATIC;
  }
}
