package com.oddlabs.tt.simulation.landscape;

import com.oddlabs.tt.simulation.model.SimulationRules;

/// Configuration parameters defining map code and unit limits.
///
/// @param mapCode the string code identifying the map/seed settings
/// @param initialUnitCount the initial unit count per player
/// @param maxUnitCount the maximum unit count per player
public record WorldParameters(String mapCode, int initialUnitCount, int maxUnitCount) {

  /// Creates world parameters using default initial and maximum unit counts from `rules`.
  public static WorldParameters withDefaults(String mapCode, SimulationRules rules) {
    SimulationRules.PlayerRules player = rules.player();
    return new WorldParameters(mapCode, player.initialUnitCount(), player.defaultMaxUnitCount());
  }

  /// Creates world parameters with an explicit `initialUnitCount` and the default maximum unit count from `rules`.
  public static WorldParameters withInitialUnits(String mapCode, int initialUnitCount, SimulationRules rules) {
    return new WorldParameters(mapCode, initialUnitCount, rules.player().defaultMaxUnitCount());
  }
}
