package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies transform baseline capture and animation wrap behavior on {@link SceneryModel}.
@NullMarked
final class SceneryModelTest {
  private static World createWorld() {
    int gridSize = 64;
    Landscape landscape = FlatLandscape.create(gridSize);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos =
        List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"), new PlayerInfo(1, Tribe.NATIVES, "Other"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static BoundingBox[] createUnitBounds() {
    BoundingBox[] bounds = new BoundingBox[Unit.Animation.values().length];
    for (int i = 0; i < bounds.length; i++) {
      bounds[i] = new BoundingBox();
    }
    return bounds;
  }

  private static void assertSteadyTransform(
      SceneryModel model, float expectedX, float expectedY, float expectedZ, float expectedAngle) {
    float[] alphas = {0f, 0.25f, 0.5f, 0.75f, 1f};
    for (float alpha : alphas) {
      assertEquals(expectedX, model.getInterpolatedPositionX(alpha), 1e-5f);
      assertEquals(expectedY, model.getInterpolatedPositionY(alpha), 1e-5f);
      assertEquals(expectedZ, model.getInterpolatedPositionZ(alpha), 1e-5f);
      assertEquals(expectedAngle, model.getInterpolatedAngle(alpha), 1e-5f);
    }
  }

  @Test
  void captiveSceneryCapturesInitialTransformAndStaysSteadyWhileAnimating() {
    World world = createWorld();
    BoundingBox[] bounds = createUnitBounds();
    CaptiveScenery westFacing =
        new CaptiveScenery(
            world,
            16f,
            24f,
            -1f,
            0f,
            Tribe.NATIVES,
            UnitType.PEON,
            bounds,
            1f,
            false,
            "captive",
            Unit.Animation.THROWING.ordinal(),
            1f,
            0.25f);
    CaptiveScenery southFacing =
        new CaptiveScenery(
            world,
            20f,
            28f,
            0f,
            -1f,
            Tribe.NATIVES,
            UnitType.PEON,
            bounds,
            1f,
            false,
            "captive",
            Unit.Animation.THROWING.ordinal(),
            1f,
            0.25f);

    float expectedWestAngle = (float) Math.atan2(0f, -1f);
    float expectedSouthAngle = (float) Math.atan2(-1f, 0f);

    assertSteadyTransform(westFacing, 16f, 24f, 5f, expectedWestAngle);
    assertSteadyTransform(southFacing, 20f, 28f, 5f, expectedSouthAngle);

    for (int i = 0; i < 10; i++) {
      westFacing.animate(0.05f);
      southFacing.animate(0.05f);
      assertSteadyTransform(westFacing, 16f, 24f, 5f, expectedWestAngle);
      assertSteadyTransform(southFacing, 20f, 28f, 5f, expectedSouthAngle);
    }
  }

  @Test
  void statueSceneryCapturesNonDefaultDirectionAcrossInterpolationAlphas() {
    World world = createWorld();
    BoundingBox[] bounds = {new BoundingBox()};
    StatueScenery statue = new StatueScenery(world, 32f, 40f, 0f, 1f, 0, bounds, 2f, false, "statue");

    assertSteadyTransform(statue, 32f, 40f, 5f, (float) Math.atan2(1f, 0f));
    Plants plants = new Plants(world, 12f, 14f, -1f, 0f, Terrain.NATIVE, 0);
    assertSteadyTransform(plants, 12f, 14f, 5f, (float) Math.atan2(0f, -1f));
  }

  @Test
  void sceneryAnimateAdvancesTicksAndWrapsAtCycleDuration() {
    World world = createWorld();
    CaptiveScenery captive =
        new CaptiveScenery(
            world,
            16f,
            16f,
            1f,
            0f,
            Tribe.NATIVES,
            UnitType.PEON,
            createUnitBounds(),
            1f,
            false,
            null,
            Unit.Animation.THROWING.ordinal(),
            1f,
            0.25f);

    assertEquals(0.25f, captive.getAnimationTicks(), 1e-6f);
    captive.animate(1.0f);
    assertEquals(0.65f, captive.getAnimationTicks(), 1e-6f);
    captive.animate(1.0f);
    assertEquals(0f, captive.getAnimationTicks(), 1e-6f);
  }
}
