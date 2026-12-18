package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.pathfinder.Occupant;

/// Harvestable resource target in the game world.
public sealed interface Supply extends Occupant permits TreeSupply, SupplyModel {
  int HITS_PER_HARVEST = 10;

  SupplyType getSupplyType();

  boolean isEmpty();

  /// {@return true if the supply was harvested}
  boolean hit();

  /// Create a new supply at the same location
  Supply respawn();

  World getWorld();
}
