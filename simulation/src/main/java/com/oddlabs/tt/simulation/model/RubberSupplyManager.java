package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.World;

/// Supply manager spawning new {@link RubberGroup} flocks up to the configured group cap.
public final class RubberSupplyManager extends SupplyManager {
  private final SimulationRules.RubberRules rubberRules;
  private int current_groups = 0;

  public RubberSupplyManager(World world) {
    super(world, world.getRules().rubber().spawnCheckIntervalSeconds());
    this.rubberRules = world.getRules().rubber();
  }

  @Override
  protected boolean shouldSpawn() {
    return current_groups < rubberRules.maxGroups();
  }

  @Override
  protected void insertSupply() {
    new RubberGroup(getWorld());
  }

  public void newGroup() {
    current_groups++;
  }

  public void emptyGroup() {
    current_groups--;
  }
}
