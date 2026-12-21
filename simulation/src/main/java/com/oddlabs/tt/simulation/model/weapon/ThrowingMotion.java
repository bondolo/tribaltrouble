package com.oddlabs.tt.simulation.model.weapon;

import io.micronaut.serde.annotation.Serdeable;

/// Flight orientation style for thrown projectile weapons.
@Serdeable
public enum ThrowingMotion {
  /// Spins around the lateral axis in flight (e.g., axes).
  ROTATING,
  /// Tracks pitch along the ballistic arc in flight (e.g., spears).
  DIRECTED
}
