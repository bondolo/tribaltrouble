package com.oddlabs.tt.simulation.landscape;

/// Procedural world map generators.
public interface WorldGenerator<T> {
  T generate(int num_players, int initial_unit_count, float random_start_pos);

  int getMetersPerWorld();
}
