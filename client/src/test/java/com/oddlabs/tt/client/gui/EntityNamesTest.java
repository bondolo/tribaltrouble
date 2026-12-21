package com.oddlabs.tt.client.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.TribeData;
import com.oddlabs.tt.simulation.model.TribeInfo;
import com.oddlabs.tt.simulation.model.UnitType;
import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests verifying all packaged tribe, building, and unit name keys resolve via {@link EntityNames}.
@NullMarked
final class EntityNamesTest {

  @Test
  void allPackagedTribeBuildingAndUnitKeysResolve() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    for (Tribe tribe : Tribe.values()) {
      TribeInfo tribeInfo = tribeData.getTribeInfo(tribe);
      String tribeName = EntityNames.getName(tribe);
      assertFalse(tribeName.isBlank(), "Blank tribe name for " + tribe);

      for (BuildingType buildingType : BuildingType.values()) {
        String buildingName = EntityNames.getName(tribeInfo.getBuildingTemplate(buildingType));
        assertFalse(buildingName.isBlank(), "Blank building name for " + tribe + "." + buildingType);
      }

      for (UnitType unitType : UnitType.values()) {
        String unitName = EntityNames.getName(tribeInfo.getUnitTemplate(unitType));
        assertFalse(unitName.isBlank(), "Blank unit name for " + tribe + "." + unitType);
      }
    }

    for (SupplyType supplyType : SupplyType.values()) {
      String supplyName = EntityNames.getName(supplyType);
      assertFalse(supplyName.isBlank(), "Blank supply name for " + supplyType);
    }
  }
}
