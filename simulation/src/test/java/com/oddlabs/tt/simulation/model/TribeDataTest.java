package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest;
import com.oddlabs.tt.simulation.model.weapon.MagicFactory;
import com.oddlabs.tt.simulation.model.weapon.WeaponFactory;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link TribeData}.
@NullMarked
final class TribeDataTest {

  private static int expectedAnimationCount(Tribe tribe, UnitType unitType) {
    return switch (unitType) {
      case CHIEFTAIN -> tribe == Tribe.VIKINGS ? 6 : 5;
      case WARRIOR_ROCK, WARRIOR_IRON, WARRIOR_RUBBER, PEON -> 4;
    };
  }

  private static void assertImmutableValidBounds(List<FixedBounds> bounds, int expectedCount) {
    assertEquals(expectedCount, bounds.size());
    assertThrows(UnsupportedOperationException.class, () -> bounds.add(FixedBounds.EMPTY));
    for (FixedBounds box : bounds) {
      assertTrue(box.isValid());
      assertEquals(-box.minX(), box.maxX(), 1e-6f);
      assertEquals(-box.minY(), box.maxY(), 1e-6f);
      assertEquals(box.maxX(), box.maxY(), 1e-6f);
    }
  }

  private static void assertFloatBits(float expected, float actual) {
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  @Test
  void testHeadlessRaceData() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    assertNotNull(tribeData);

    for (Tribe tribe : Tribe.values()) {
      TribeInfo tribeInfo = tribeData.getTribeInfo(tribe);
      assertNotNull(tribeInfo, "TribeInfo missing for " + tribe);
      assertEquals(tribe, tribeInfo.getTribe());

      // Validate buildings
      for (BuildingType buildingType : BuildingType.values()) {
        BuildingTemplate buildingTemplate = tribeInfo.getBuildingTemplate(buildingType);
        assertNotNull(buildingTemplate, "BuildingTemplate missing for " + buildingType);
        assertEquals(buildingType, buildingTemplate.getBuildingType());
        assertFalse(buildingTemplate.getNameKey().isBlank());
        assertTrue(buildingTemplate.getMaxHitPoints() > 0);
        assertNotNull(buildingTemplate.getRoleFactory());
        assertImmutableValidBounds(buildingTemplate.getBuiltBounds(), 1);
        assertImmutableValidBounds(buildingTemplate.getHalfbuiltBounds(), 1);
        assertImmutableValidBounds(buildingTemplate.getStartBounds(), 1);
      }

      // Validate units
      for (UnitType unitType : UnitType.values()) {
        UnitTemplate unitTemplate = tribeInfo.getUnitTemplate(unitType);
        assertNotNull(unitTemplate, "UnitTemplate missing for " + unitType);
        assertFalse(unitTemplate.getNameKey().isBlank());
        assertTrue(unitTemplate.getMaxHitPoints() > 0);
        assertTrue(unitTemplate.getMetersPerSecond() > 0);
        assertImmutableValidBounds(unitTemplate.getBounds(), expectedAnimationCount(tribe, unitType));
      }

      // Validate magics
      assertFalse(tribeInfo.getMagics().isEmpty());
      for (MagicType magicType : tribeInfo.getMagics()) {
        assertNotNull(tribeInfo.getMagicFactory(magicType));
      }
    }
  }

  @Test
  void testDerivedFootprintsAndThrowRange() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    BuildingFootprints footprints = tribeData.buildingFootprints();
    assertEquals(5, footprints.quartersSize());
    assertEquals(5, footprints.armorySize());
    assertEquals(5, footprints.maxBuildingSize());
    assertFloatBits(6f, tribeData.maxThrowRange());
  }

  @Test
  void testWeaponSpecsAndLegacyReleaseRatioSelection() throws IOException {
    TribesManifest manifest = TribesManifest.load();
    GeometryBounds geometry = GeometryBounds.load();
    TribeData legacy = TribeData.fromManifest(manifest, geometry, true);
    TribeData modern = TribeData.fromManifest(manifest, geometry, false);

    for (UnitType warriorType : List.of(UnitType.WARRIOR_ROCK, UnitType.WARRIOR_IRON, UnitType.WARRIOR_RUBBER)) {
      WeaponFactory legacyNative = legacy.getTribeInfo(Tribe.NATIVES).getUnitTemplate(warriorType).getWeaponFactory();
      WeaponFactory modernNative = modern.getTribeInfo(Tribe.NATIVES).getUnitTemplate(warriorType).getWeaponFactory();
      assertEquals(warriorType.getWeaponTier(), legacyNative.getTier());
      assertFloatBits(46f / 100f, legacyNative.getReleaseRatio());
      assertFloatBits(44f / 100f, modernNative.getReleaseRatio());

      WeaponFactory legacyViking = legacy.getTribeInfo(Tribe.VIKINGS).getUnitTemplate(warriorType).getWeaponFactory();
      WeaponFactory modernViking = modern.getTribeInfo(Tribe.VIKINGS).getUnitTemplate(warriorType).getWeaponFactory();
      assertEquals(warriorType.getWeaponTier(), legacyViking.getTier());
      assertFloatBits(29f / 58f, legacyViking.getReleaseRatio());
      assertFloatBits(29f / 58f, modernViking.getReleaseRatio());
    }

    TribeData defaults = SimulationData.load().tribeData();
    float expectedNativeRatio = AppConfig.LEGACY_DETERMINISTIC ? 46f / 100f : 44f / 100f;
    assertFloatBits(
        expectedNativeRatio,
        defaults
            .getTribeInfo(Tribe.NATIVES)
            .getUnitTemplate(UnitType.WARRIOR_ROCK)
            .getWeaponFactory()
            .getReleaseRatio());
  }

  @Test
  void testMagicOrderAndTimings() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    TribeInfo vikings = tribeData.getTribeInfo(Tribe.VIKINGS);
    TribeInfo natives = tribeData.getTribeInfo(Tribe.NATIVES);

    assertEquals(List.of(MagicType.STUN, MagicType.SONIC_BLAST), vikings.getMagics());
    assertEquals(List.of(MagicType.POISON_FOG, MagicType.LIGHTNING_CLOUD), natives.getMagics());

    MagicFactory stun = vikings.getMagicFactory(MagicType.STUN);
    assertFloatBits(36f, stun.getHitRadius());
    assertFloatBits(6f, stun.getSecondsPerAnim());
    assertFloatBits((57f / 159f) * 6f, stun.getSecondsPerInit());
    assertFloatBits((100f / 159f) * 6f, stun.getSecondsPerRelease());

    MagicFactory lightning = natives.getMagicFactory(MagicType.LIGHTNING_CLOUD);
    assertFloatBits(0f, lightning.getHitRadius());
    assertFloatBits(5f, lightning.getSecondsPerAnim());
    assertFloatBits((80f / 224f) * 5f, lightning.getSecondsPerInit());
    assertFloatBits((163f / 224f) * 5f, lightning.getSecondsPerRelease());
  }

  @Test
  void testTypedHitOffsets() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    assertFloatBits(0.7f, tribeData.getTribeInfo(Tribe.NATIVES).getUnitTemplate(UnitType.PEON).getHitOffsetZ());
    assertFloatBits(1.2f, tribeData.getTribeInfo(Tribe.VIKINGS).getUnitTemplate(UnitType.WARRIOR_ROCK).getHitOffsetZ());

    BuildingTemplate vikingTower = tribeData.getTribeInfo(Tribe.VIKINGS).getBuildingTemplate(BuildingType.TOWER);
    assertFloatBits(0f, vikingTower.getHitOffsetZ(Building.BuildStage.START));
    assertFloatBits(2f, vikingTower.getHitOffsetZ(Building.BuildStage.HALFBUILT));
    assertFloatBits(7.5f, vikingTower.getHitOffsetZ(Building.BuildStage.BUILT));
    assertFloatBits(7.5f, vikingTower.getHitOffsetZ(Building.BuildStage.UNPLACED));
  }
}
