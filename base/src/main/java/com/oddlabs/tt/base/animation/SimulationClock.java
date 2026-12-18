package com.oddlabs.tt.base.animation;

/// Interface providing deterministic simulation tick clock and game timer queries.
public interface SimulationClock {
  /// {@return the current simulation tick number}
  int getTick();

  /// {@return seconds per simulation tick}
  float getSecondsPerTick();
}
