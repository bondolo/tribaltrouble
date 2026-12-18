package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.VisualPattern;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies neutral-unit mask colors and selection highlight resolution without changing model decal colors.
@NullMarked
final class SelectableVisitorTest {
  private static final Color.Linear RED = new Color.Linear(1f, 0f, 0f, 1f);
  private static final Color.Linear GREEN = new Color.Linear(0f, 1f, 0f, 1f);
  private static final Color.Linear BLUE = new Color.Linear(0f, 0f, 1f, 1f);

  private static World createWorld() {
    List<PlayerInfo> playerInfos =
        List.of(
            new PlayerInfo(0, Tribe.VIKINGS, "Player"),
            new PlayerInfo(0, Tribe.VIKINGS, "Ally"),
            new PlayerInfo(PlayerInfo.TEAM_NEUTRAL, Tribe.VIKINGS, "Neutral"));
    return TestWorlds.flat(64, playerInfos);
  }

  @Test
  void neutralUnitsUseWhiteMaskButRetainTheirOwnerColor() {
    World world = createWorld();
    PlayerColors playerColors = PlayerColors.of(world, RED, GREEN, BLUE);
    Player neutral = world.getPlayers().get(2);
    Unit neutralUnit = new Unit(neutral, 16f, 16f, null, neutral.getTribeInfo().getUnitTemplate(UnitType.PEON));

    assertEquals(Color.Linear.WHITE, SelectableVisitor.resolveMaskColor(neutralUnit, playerColors));
    assertEquals(BLUE, SelectableVisitor.getTeamColor(neutralUnit, playerColors));
  }

  @Test
  void alliedUnitsAndNeutralBuildingsKeepTheirOwnerColor() {
    World world = createWorld();
    PlayerColors playerColors = PlayerColors.of(world, RED, GREEN, BLUE);
    Player ally = world.getPlayers().get(1);
    Player neutral = world.getPlayers().get(2);
    Unit allyUnit = new Unit(ally, 24f, 24f, null, ally.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Building neutralBuilding =
        new Building(neutral, neutral.getTribeInfo().getBuildingTemplate(BuildingType.TOWER), 32, 32);

    assertEquals(GREEN, SelectableVisitor.resolveMaskColor(allyUnit, playerColors));
    assertEquals(BLUE, SelectableVisitor.resolveMaskColor(neutralBuilding, playerColors));
  }

  @Test
  void selectionColorFallsBackToResolvedPlayerColorWhenUnhovered() {
    World world = createWorld();
    PlayerColors playerColors = PlayerColors.of(world, RED, GREEN, BLUE);
    Player localPlayer = world.getPlayers().getFirst();
    Player ally = world.getPlayers().get(1);
    Unit allyUnit = new Unit(ally, 24f, 24f, null, ally.getTribeInfo().getUnitTemplate(UnitType.PEON));

    assertEquals(
        VisualPattern.NEUTRAL.selectedColor,
        SelectableVisitor.resolveSelectionColor(allyUnit, localPlayer, playerColors, true, false));
    assertEquals(
        VisualPattern.NEUTRAL.hoveredColor,
        SelectableVisitor.resolveSelectionColor(allyUnit, localPlayer, playerColors, false, true));
    assertEquals(GREEN, SelectableVisitor.resolveSelectionColor(allyUnit, localPlayer, playerColors, false, false));
  }
}
