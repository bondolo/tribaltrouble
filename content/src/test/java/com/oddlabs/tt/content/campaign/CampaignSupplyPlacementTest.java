package com.oddlabs.tt.content.campaign;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.content.campaign.natives.NativeCampaign;
import com.oddlabs.tt.content.campaign.viking.VikingCampaign;
import com.oddlabs.tt.procedural.landscape.IslandGenerator;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.SupplyPlacement;
import com.oddlabs.tt.simulation.model.SimulationData;
import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies that campaign islands opt into legacy supply placement and preserve hardcoded prop and building footprints.
@NullMarked
final class CampaignSupplyPlacementTest {
  private final BuildingFootprints footprints;

  CampaignSupplyPlacementTest() throws IOException {
    this.footprints = SimulationData.load().tribeData().buildingFootprints();
  }

  private static CampaignInGameInfo createCampaignInfo() {
    return new CampaignInGameInfo(
        new CampaignState(new int[] {CampaignState.ISLAND_AVAILABLE}), () -> "obj", () -> {}, () -> {});
  }

  @Test
  void nativeIsland1PlacesIronInsideCaptiveThrallRingAndLeavesCaptiveTilesFree() {
    CampaignInGameInfo info = createCampaignInfo();
    IslandConfig config = new IslandConfig(Terrain.VIKING, 256, 0.75f, 1f, 0.5f, 1);

    Landscape landscape =
        new IslandGenerator(config, info.useLegacySupplyPlacement(), footprints)
            .generate(3, NativeCampaign.MAX_UNITS, 0f);

    assertTrue(landscape.iron().contains(new SupplyPlacement(51, 95)));
    assertTrue(landscape.iron().contains(new SupplyPlacement(49, 97)));
    assertTrue(landscape.rocks().contains(new SupplyPlacement(49, 96)));

    int[][] captiveTiles = {
      {48, 96},
      {48, 95},
      {48, 98},
      {49, 98},
      {50, 97},
      {51, 96},
      {51, 94},
      {52, 96},
      {52, 94},
      {50, 95},
    };
    for (int[] tile : captiveTiles) {
      assertFalse(
          isOccupied(landscape, tile[0], tile[1]),
          "Captive tile (" + tile[0] + ", " + tile[1] + ") must remain unobstructed");
    }
  }

  @Test
  void nativeIsland3KeepsQuartersAndArmoryFootprintsClear() {
    CampaignInGameInfo info = createCampaignInfo();
    IslandConfig config = new IslandConfig(Terrain.VIKING, 512, 1f, 1f, 0f, 808208041);

    Landscape landscape =
        new IslandGenerator(config, info.useLegacySupplyPlacement(), footprints)
            .generate(3, NativeCampaign.MAX_UNITS, 0f);

    assertFootprintClear(landscape, 96, 145, 4);
    assertFootprintClear(landscape, 126, 135, 4);
  }

  @Test
  void nativeIsland4KeepsTowerFootprintsClear() {
    CampaignInGameInfo info = createCampaignInfo();
    IslandConfig config = new IslandConfig(Terrain.VIKING, 512, 0.8f, 0.8f, 0.8f, 19 * 19);

    Landscape landscape =
        new IslandGenerator(config, info.useLegacySupplyPlacement(), footprints)
            .generate(3, NativeCampaign.MAX_UNITS, 0f);

    assertFootprintClear(landscape, 165, 167, 2);
    assertFootprintClear(landscape, 173, 175, 2);
  }

  @Test
  void vikingIsland8KeepsTowerFootprintsClear() {
    CampaignInGameInfo info = createCampaignInfo();
    IslandConfig config = new IslandConfig(Terrain.NATIVE, 1024, 1f, 1f, 0f, 285914281);

    Landscape landscape =
        new IslandGenerator(config, info.useLegacySupplyPlacement(), footprints)
            .generate(3, VikingCampaign.MAX_UNITS, 0f);

    assertFootprintClear(landscape, 203, 267, 2);
    assertFootprintClear(landscape, 302, 370, 2);
  }

  @Test
  void vikingIsland13KeepsTowerFootprintClear() {
    CampaignInGameInfo info = createCampaignInfo();
    IslandConfig config = new IslandConfig(Terrain.NATIVE, 512, 1f, 1f, 0.8f, 16);

    Landscape landscape =
        new IslandGenerator(config, info.useLegacySupplyPlacement(), footprints)
            .generate(2, VikingCampaign.MAX_UNITS, 0f);

    assertFootprintClear(landscape, 90, 52, 2);
  }

  private static void assertFootprintClear(Landscape landscape, int centerX, int centerY, int radius) {
    for (int dx = -radius; dx <= radius; dx++) {
      for (int dy = -radius; dy <= radius; dy++) {
        int x = centerX + dx;
        int y = centerY + dy;
        assertFalse(isOccupied(landscape, x, y), "Expected (" + x + ", " + y + ") to be unoccupied");
      }
    }
  }

  private static boolean isOccupied(Landscape landscape, int x, int y) {
    return landscape.trees().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.palmTrees().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.rocks().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.iron().stream().anyMatch(p -> p.x() == x && p.y() == y);
  }
}
