package com.oddlabs.tt.simulation.landscape;

/// Procedural world map generators.
@FunctionalInterface
public interface WorldGenerator {
  Landscape generate(int num_players, int initial_unit_count, float random_start_pos);
}
