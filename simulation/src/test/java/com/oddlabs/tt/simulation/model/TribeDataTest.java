package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Tribe;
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
  void testTribeNames() {
    assertEquals("Natives", TribeData.getTribeName(Tribe.NATIVES));
    assertEquals("Vikings", TribeData.getTribeName(Tribe.VIKINGS));
  }
}
