package com.oddlabs.tt.simulation.model;

import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/// Tier of finished weaponry manufactured in armories and equipped by warriors.
@Serdeable
public enum WeaponTier {
  /// Tier-1 rock weaponry (Rock Axe / Rock Spear).
  ROCK(SupplyType.ROCK, DeployType.ROCK_WARRIOR),

  /// Tier-2 iron weaponry (Iron Axe / Iron Spear).
  IRON(SupplyType.IRON, DeployType.IRON_WARRIOR),

  /// Tier-3 rubber weaponry (Rubber Axe / Rubber Spear).
  RUBBER(SupplyType.RUBBER, DeployType.RUBBER_WARRIOR);

  private final SupplyType supplyType;
  private final DeployType deployType;

  WeaponTier(SupplyType supplyType, DeployType deployType) {
    this.supplyType = supplyType;
    this.deployType = deployType;
  }

  public SupplyType getSupplyType() {
    return supplyType;
  }

  public DeployType getDeployType() {
    return deployType;
  }

  public UnitType getUnitType() {
    return switch (this) {
      case ROCK -> UnitType.WARRIOR_ROCK;
      case IRON -> UnitType.WARRIOR_IRON;
      case RUBBER -> UnitType.WARRIOR_RUBBER;
    };
  }

  public static @Nullable WeaponTier fromDeployType(DeployType deployType) {
    return switch (deployType) {
      case ROCK_WARRIOR -> ROCK;
      case IRON_WARRIOR -> IRON;
      case RUBBER_WARRIOR -> RUBBER;
      default -> null;
    };
  }
}
