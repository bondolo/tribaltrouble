package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Tribe;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link TribeData}.
class TribeDataTest {

  @Test
  void testHeadlessRaceData() {
    TribeData tribeData = new TribeData();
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
        assertNotNull(buildingTemplate.getBuiltBounds());
        assertTrue(buildingTemplate.getBuiltBounds().length > 0);
        assertNotNull(buildingTemplate.getHalfbuiltBounds());
        assertTrue(buildingTemplate.getHalfbuiltBounds().length > 0);
        assertNotNull(buildingTemplate.getStartBounds());
        assertTrue(buildingTemplate.getStartBounds().length > 0);
      }

      // Validate units
      for (UnitType unitType : UnitType.values()) {
        UnitTemplate unitTemplate = tribeInfo.getUnitTemplate(unitType);
        assertNotNull(unitTemplate, "UnitTemplate missing for " + unitType);
        assertTrue(unitTemplate.getMaxHitPoints() > 0);
        assertTrue(unitTemplate.getMetersPerSecond() > 0);
        assertNotNull(unitTemplate.getBounds());
        assertTrue(unitTemplate.getBounds().length > 0);
        assertNotNull(unitTemplate.getAnimationType(Unit.Animation.IDLING));
        assertNotNull(unitTemplate.getAnimationType(Unit.Animation.MOVING));
        assertNotNull(unitTemplate.getAnimationType(Unit.Animation.DYING));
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
