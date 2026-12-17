package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies neutral-unit mask colors without changing model decal colors.
@NullMarked
final class SelectableVisitorTest {
  private static World createWorld() {
    int gridSize = 64;
    Landscape landscape = FlatLandscape.create(gridSize);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos =
        List.of(
            new PlayerInfo(0, Tribe.VIKINGS, "Player"),
            new PlayerInfo(0, Tribe.VIKINGS, "Ally"),
            new PlayerInfo(PlayerInfo.TEAM_NEUTRAL, Tribe.VIKINGS, "Neutral"));
    Color.Linear[] playerColors = {
      new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 1f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)
    };
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  @Test
  void neutralUnitsUseWhiteMaskButRetainTheirOwnerColor() {
    World world = createWorld();
    Player neutral = world.getPlayers().get(2);
    Unit neutralUnit = new Unit(neutral, 16f, 16f, null, neutral.getTribeInfo().getUnitTemplate(UnitType.PEON));

    assertEquals(Color.Linear.WHITE, SelectableVisitor.resolveMaskColor(neutralUnit));
    assertEquals(neutral.getColor(), SelectableVisitor.getTeamColor(neutralUnit));
  }

  @Test
  void alliedUnitsAndNeutralBuildingsKeepTheirOwnerColor() {
    World world = createWorld();
    Player ally = world.getPlayers().get(1);
    Player neutral = world.getPlayers().get(2);
    Unit allyUnit = new Unit(ally, 24f, 24f, null, ally.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Building neutralBuilding =
        new Building(neutral, neutral.getTribeInfo().getBuildingTemplate(BuildingType.TOWER), 32, 32);

    assertEquals(ally.getColor(), SelectableVisitor.resolveMaskColor(allyUnit));
    assertEquals(neutral.getColor(), SelectableVisitor.resolveMaskColor(neutralBuilding));
  }
}
