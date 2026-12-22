package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/// Unit tests verifying {@link WeaponTier} mappings and externalized {@link SimulationRules.WeaponTierRules} values.
@NullMarked
final class WeaponTierTest {
  private static SimulationRules rules;

  @BeforeAll
  static void loadRules() throws IOException {
    rules = SimulationData.load().rules();
  }

  @Test
  void testRockWeaponProperties() {
    WeaponTier tier = WeaponTier.ROCK;
    SimulationRules.WeaponTierRules tierRules = rules.weaponTier(tier);
    assertSame(SupplyType.ROCK, tier.getSupplyType());
    assertSame(DeployType.ROCK_WARRIOR, tier.getDeployType());
    assertEquals(40f, tierRules.buildManSeconds());
    assertEquals(1, tierRules.statusMultiplier());

    Cost cost = tierRules.cost();
    assertEquals(2, cost.getCost(SupplyType.WOOD));
    assertEquals(1, cost.getCost(SupplyType.ROCK));
    assertEquals(0, cost.getCost(SupplyType.IRON));
    assertEquals(0, cost.getCost(SupplyType.RUBBER));
  }

  @Test
  void testIronWeaponProperties() {
    WeaponTier tier = WeaponTier.IRON;
    SimulationRules.WeaponTierRules tierRules = rules.weaponTier(tier);
    assertSame(SupplyType.IRON, tier.getSupplyType());
    assertSame(DeployType.IRON_WARRIOR, tier.getDeployType());
    assertEquals(80f, tierRules.buildManSeconds());
    assertEquals(3, tierRules.statusMultiplier());

    Cost cost = tierRules.cost();
    assertEquals(2, cost.getCost(SupplyType.WOOD));
    assertEquals(0, cost.getCost(SupplyType.ROCK));
    assertEquals(1, cost.getCost(SupplyType.IRON));
    assertEquals(0, cost.getCost(SupplyType.RUBBER));
  }

  @Test
  void testRubberWeaponProperties() {
    WeaponTier tier = WeaponTier.RUBBER;
    SimulationRules.WeaponTierRules tierRules = rules.weaponTier(tier);
    assertSame(SupplyType.RUBBER, tier.getSupplyType());
    assertSame(DeployType.RUBBER_WARRIOR, tier.getDeployType());
    assertEquals(120f, tierRules.buildManSeconds());
    assertEquals(8, tierRules.statusMultiplier());

    Cost cost = tierRules.cost();
    assertEquals(2, cost.getCost(SupplyType.WOOD));
    assertEquals(1, cost.getCost(SupplyType.ROCK));
    assertEquals(1, cost.getCost(SupplyType.IRON));
    assertEquals(1, cost.getCost(SupplyType.RUBBER));
  }

  @Test
  void testFromDeployTypeMapping() {
    assertSame(WeaponTier.ROCK, WeaponTier.fromDeployType(DeployType.ROCK_WARRIOR));
    assertSame(WeaponTier.IRON, WeaponTier.fromDeployType(DeployType.IRON_WARRIOR));
    assertSame(WeaponTier.RUBBER, WeaponTier.fromDeployType(DeployType.RUBBER_WARRIOR));
    assertNull(WeaponTier.fromDeployType(DeployType.PEON));
    assertNull(WeaponTier.fromDeployType(DeployType.PEON_HARVEST_TREE));
  }

  @Test
  void testUnitTypeRoundTripAndSpeeds() {
    for (WeaponTier tier : WeaponTier.values()) {
      UnitType unitType = tier.getUnitType();
      assertSame(tier, unitType.getWeaponTier());
      assertSame(unitType, unitType.getWeaponTier().getUnitType());
    }
    assertNull(UnitType.PEON.getWeaponTier());
    assertNull(UnitType.CHIEFTAIN.getWeaponTier());
    assertEquals(20f, rules.weaponTier(WeaponTier.ROCK).flightMetersPerSecond());
    assertEquals(25f, rules.weaponTier(WeaponTier.IRON).flightMetersPerSecond());
    assertEquals(30f, rules.weaponTier(WeaponTier.RUBBER).flightMetersPerSecond());
  }
}
