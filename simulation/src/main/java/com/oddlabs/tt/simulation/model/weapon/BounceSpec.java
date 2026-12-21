package com.oddlabs.tt.simulation.model.weapon;

import org.jspecify.annotations.Nullable;

/// Bounce behaviour configuration for thrown weapons that ricochet between nearby enemies.
public record BounceSpec(int scanRadius, float bounceChance, @Nullable Float bouncingMetersPerSecond) {
  public BounceSpec {
    if (scanRadius <= 0) {
      throw new IllegalArgumentException("scanRadius must be > 0, got " + scanRadius);
    }
    if (!Float.isFinite(bounceChance) || bounceChance <= 0f || bounceChance > 1f) {
      throw new IllegalArgumentException("bounceChance must be finite and in (0, 1], got " + bounceChance);
    }
    if (bouncingMetersPerSecond != null
        && (!Float.isFinite(bouncingMetersPerSecond) || bouncingMetersPerSecond <= 0f)) {
      throw new IllegalArgumentException(
          "bouncingMetersPerSecond must be finite and > 0, got " + bouncingMetersPerSecond);
    }
  }
}
