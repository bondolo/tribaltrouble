package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.Plants;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies decal and team mask color resolution for all {@link com.oddlabs.tt.simulation.model.SceneryModel} subtypes.
@NullMarked
final class SceneryRenderColorsTest {
  private static World createWorld() {
    int gridSize = 64;
    Landscape landscape = FlatLandscape.create(gridSize);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos =
        List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"), new PlayerInfo(1, Tribe.NATIVES, "Other"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  @Test
  void resolvesTeamAndMaskColorsBySceneryType() {
    World world = createWorld();
    BoundingBox[] bounds = {new BoundingBox()};

    CaptiveScenery captive =
        new CaptiveScenery(world, 8f, 8f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, 0f, false, null, 0, 1f, 0f);
    GodScenery god = new GodScenery(world, 10f, 10f, 1f, 0f, Tribe.VIKINGS, bounds, 0f, false, null, 0, 1f, 0f);
    RallyPointScenery rally = new RallyPointScenery(world, 12f, 12f, 1f, 0f, Tribe.NATIVES, bounds);
    StatueScenery statue = new StatueScenery(world, 14f, 14f, 1f, 0f, 0, bounds, 2f, false, "statue");
    Plants plants = new Plants(world, 16f, 16f, 1f, 0f, Terrain.NATIVE, 0);

    assertEquals(Color.Linear.WHITE, RenderState.resolveSceneryTeamColor(captive));
    assertEquals(Color.Linear.WHITE, RenderState.resolveSceneryMaskColor(captive));

    assertEquals(Color.Linear.WHITE, RenderState.resolveSceneryTeamColor(god));
    assertEquals(Color.Linear.WHITE, RenderState.resolveSceneryMaskColor(god));

    assertEquals(Color.Linear.WHITE, RenderState.resolveSceneryTeamColor(rally));
    assertEquals(Color.Linear.TRANSPARENT, RenderState.resolveSceneryMaskColor(rally));

    assertEquals(Color.Linear.TRANSPARENT, RenderState.resolveSceneryTeamColor(statue));
    assertEquals(Color.Linear.TRANSPARENT, RenderState.resolveSceneryMaskColor(statue));

    assertEquals(Color.Linear.TRANSPARENT, RenderState.resolveSceneryTeamColor(plants));
    assertEquals(Color.Linear.TRANSPARENT, RenderState.resolveSceneryMaskColor(plants));
  }

  @Test
  void detectsSceneryShadowEligibility() {
    World world = createWorld();
    BoundingBox[] bounds = {new BoundingBox()};

    CaptiveScenery shadowedCaptive =
        new CaptiveScenery(world, 8f, 8f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, 1.5f, false, null, 0, 1f, 0f);
    CaptiveScenery unshadowedCaptive =
        new CaptiveScenery(world, 8f, 8f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, 0f, false, null, 0, 1f, 0f);
    GodScenery god = new GodScenery(world, 10f, 10f, 1f, 0f, Tribe.VIKINGS, bounds, 4.5f, false, null, 0, 1f, 0f);
    StatueScenery statue = new StatueScenery(world, 14f, 14f, 1f, 0f, 0, bounds, 2.6f, false, "statue");
    RallyPointScenery rally = new RallyPointScenery(world, 12f, 12f, 1f, 0f, Tribe.NATIVES, bounds);
    Plants plants = new Plants(world, 16f, 16f, 1f, 0f, Terrain.NATIVE, 0);

    assertTrue(RenderState.hasSceneryShadow(shadowedCaptive));
    assertTrue(RenderState.hasSceneryShadow(god));
    assertTrue(RenderState.hasSceneryShadow(statue));
    assertFalse(RenderState.hasSceneryShadow(unshadowedCaptive));
    assertFalse(RenderState.hasSceneryShadow(rally));
    assertFalse(RenderState.hasSceneryShadow(plants));
  }
}
