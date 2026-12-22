package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.animation.Animated;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.ArrayList;
import java.util.List;

/// Manages periodic replenishment and respawning of world resources and supplies.
public class SupplyManager implements Animated {
  private final List<Supply> empty_supplies = new ArrayList<>();
  private final World world;
  private final SimulationRules.SupplyRules supplyRules;
  private final float sleepTime;

  private int total_num_supplies = 0;
  private float time;

  public SupplyManager(World world) {
    this(world, world.getRules().supplies().respawnCheckIntervalSeconds());
  }

  protected SupplyManager(World world, float sleepTime) {
    this.world = world;
    this.supplyRules = world.getRules().supplies();
    this.sleepTime = sleepTime;
    this.time = sleepTime;
    world.getAnimationManagerGameTime().registerAnimation(this);
  }

  protected final World getWorld() {
    return world;
  }

  private void resetCounter() {
    time = sleepTime;
  }

  public final void debugSpawnSupply() {
    if (!empty_supplies.isEmpty()) insertSupply();
  }

  public final void newSupply() {
    total_num_supplies++;
  }

  public final void emptySupply(Supply supply) {
    empty_supplies.add(supply);
  }

  @Override
  public final void animate(float dt) {
    if (time < 0) {
      resetCounter();
      if (shouldSpawn()) insertSupply();
    }
    time -= dt;
  }

  protected boolean shouldSpawn() {
    return (int) (total_num_supplies * supplyRules.maxEmptyFraction()) < empty_supplies.size();
  }

  protected void insertSupply() {
    int index = world.getRandom().nextInt(empty_supplies.size());
    Supply supply = empty_supplies.get(index);
    boolean occupied = world.getUnitGrid().isGridOccupied(supply.getGridX(), supply.getGridY());
    if (!occupied) {
      empty_supplies.remove(supply);
      supply.respawn();
    }
  }
}
