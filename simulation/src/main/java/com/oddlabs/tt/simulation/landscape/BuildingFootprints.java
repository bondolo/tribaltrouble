package com.oddlabs.tt.simulation.landscape;

/// Building footprint sizes used during procedural build-map and starting-location generation.
public record BuildingFootprints(int quartersSize, int armorySize, int maxBuildingSize) {
  public BuildingFootprints {
    if (quartersSize <= 0) {
      throw new IllegalArgumentException("quartersSize must be > 0, got " + quartersSize);
    }
    if (armorySize <= 0) {
      throw new IllegalArgumentException("armorySize must be > 0, got " + armorySize);
    }
    int requiredMax = Math.max(quartersSize, armorySize);
    if (maxBuildingSize < requiredMax) {
      throw new IllegalArgumentException("maxBuildingSize (" + maxBuildingSize + ") must be >= " + requiredMax);
    }
    if (maxBuildingSize > Byte.MAX_VALUE) {
      throw new IllegalArgumentException("maxBuildingSize must be <= " + Byte.MAX_VALUE + ", got " + maxBuildingSize);
    }
  }
}
