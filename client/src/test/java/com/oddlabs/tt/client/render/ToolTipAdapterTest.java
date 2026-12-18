package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup.TreeType;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.LandscapeTarget;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.RockSupply;
import com.oddlabs.tt.simulation.model.RubberGroup;
import com.oddlabs.tt.simulation.model.RubberSupply;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies {@link ToolTipAdapter#supportsToolTip} classification across world targets.
@NullMarked
final class ToolTipAdapterTest {

  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(64);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  @Test
  void supportsToolTipForSelectablesSuppliesAndScenery() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    BoundingBox[] bounds = {new BoundingBox(-1f, 1f, -1f, 1f, 0f, 1f)};

    Unit unit =
        new Unit(
            player,
            UnitGrid.coordinateFromGrid(10),
            UnitGrid.coordinateFromGrid(10),
            null,
            player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Building building = new Building(player, player.getTribeInfo().getBuildingTemplate(BuildingType.QUARTERS), 20, 20);
    RockSupply rock =
        new RockSupply(world, 6, 6, UnitGrid.coordinateFromGrid(6), UnitGrid.coordinateFromGrid(6), false);
    IronSupply iron =
        new IronSupply(world, 8, 8, UnitGrid.coordinateFromGrid(8), UnitGrid.coordinateFromGrid(8), false);
    RubberSupply rubber =
        new RubberSupply(
            world,
            12,
            12,
            UnitGrid.coordinateFromGrid(12),
            UnitGrid.coordinateFromGrid(12),
            new RubberGroup(world),
            UnitGrid.coordinateFromGrid(12) + 1f,
            UnitGrid.coordinateFromGrid(12) + 1f);
    TreeSupply tree =
        world
            .getTreeRoot()
            .spawnTree(world, TreeType.PINE, UnitGrid.coordinateFromGrid(14), UnitGrid.coordinateFromGrid(14));
    StatueScenery statue = new StatueScenery(world, 32f, 32f, 1f, 0f, 0, bounds, false, "statue");
    CaptiveScenery captive =
        new CaptiveScenery(world, 34f, 34f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, null);
    GodScenery god = new GodScenery(world, 36f, 36f, 1f, 0f, Tribe.VIKINGS, bounds, false, null);
    RallyPointScenery rally = new RallyPointScenery(world, 38f, 38f, 1f, 0f, Tribe.NATIVES, bounds);

    assertTrue(ToolTipAdapter.supportsToolTip(unit));
    assertTrue(ToolTipAdapter.supportsToolTip(building));
    assertTrue(ToolTipAdapter.supportsToolTip(rock));
    assertTrue(ToolTipAdapter.supportsToolTip(iron));
    assertTrue(ToolTipAdapter.supportsToolTip(rubber));
    assertTrue(ToolTipAdapter.supportsToolTip(tree));
    assertTrue(ToolTipAdapter.supportsToolTip(statue));
    assertTrue(ToolTipAdapter.supportsToolTip(captive));
    assertTrue(ToolTipAdapter.supportsToolTip(god));
    assertTrue(ToolTipAdapter.supportsToolTip(rally));
  }

  @Test
  void doesNotSupportToolTipForNullOrLandscapeLocations() {
    assertFalse(ToolTipAdapter.supportsToolTip(null));
    assertFalse(ToolTipAdapter.supportsToolTip(new LandscapeTarget(5, 5)));
    assertFalse(ToolTipAdapter.supportsToolTip(new Picker.LandscapeLocation(10f, 10f)));
  }
}
