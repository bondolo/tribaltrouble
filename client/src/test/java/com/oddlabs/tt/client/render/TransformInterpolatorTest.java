package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.TransformInterpolator;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies {@link TransformInterpolator} pose caching, tick advancement, angle wrap, teleport snap, and alpha clock.
@NullMarked
final class TransformInterpolatorTest {

  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(64);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static BoundingBox[] createUnitBounds() {
    BoundingBox[] bounds = new BoundingBox[UnitAnimation.values().length];
    for (int i = 0; i < bounds.length; i++) {
      bounds[i] = new BoundingBox();
    }
    return bounds;
  }

  private static void assertSteadyTransform(
      TransformInterpolator interpolator,
      Model model,
      float expectedX,
      float expectedY,
      float expectedZ,
      float expectedAngle) {
    float[] alphas = {0f, 0.25f, 0.5f, 0.75f, 1f};
    for (float alpha : alphas) {
      assertEquals(expectedX, interpolator.getPositionX(model, alpha), 1e-5f);
      assertEquals(expectedY, interpolator.getPositionY(model, alpha), 1e-5f);
      assertEquals(expectedZ, interpolator.getPositionZ(model, alpha), 1e-5f);
      assertEquals(expectedAngle, interpolator.getAngle(model, alpha), 1e-5f);
    }
  }

  @Test
  void firstSeenSceneryAndBuildingsStaySteadyWithoutOrientationOrZWhipping() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    try (TransformInterpolator interpolator = new TransformInterpolator(world)) {
      BoundingBox[] unitBounds = createUnitBounds();
      CaptiveScenery westFacing =
          new CaptiveScenery(world, 16f, 24f, -1f, 0f, Tribe.NATIVES, UnitType.PEON, unitBounds, false, "captive");
      CaptiveScenery southFacing =
          new CaptiveScenery(world, 20f, 28f, 0f, -1f, Tribe.NATIVES, UnitType.PEON, unitBounds, false, "captive");
      StatueScenery statue =
          new StatueScenery(world, 32f, 40f, 0f, 1f, 0, new BoundingBox[] {new BoundingBox()}, false, "statue");

      float westAngle = (float) Math.atan2(0f, -1f);
      float southAngle = (float) Math.atan2(-1f, 0f);
      float northAngle = (float) Math.atan2(1f, 0f);

      assertSteadyTransform(interpolator, westFacing, 16f, 24f, 5f, westAngle);
      assertSteadyTransform(interpolator, southFacing, 20f, 28f, 5f, southAngle);
      assertSteadyTransform(interpolator, statue, 32f, 40f, 5f, northAngle);

      for (int i = 0; i < 5; i++) {
        world.tick();
        assertSteadyTransform(interpolator, westFacing, 16f, 24f, 5f, westAngle);
        assertSteadyTransform(interpolator, southFacing, 20f, 28f, 5f, southAngle);
      }

      var quartersTemplate = player.getTribeInfo().getBuildingTemplate(BuildingType.QUARTERS);
      Building unplaced = new Building(player, quartersTemplate, 1, 1);
      assertSteadyTransform(
          interpolator, unplaced, UnitGrid.coordinateFromGrid(1), UnitGrid.coordinateFromGrid(1), 0f, 0f);

      Building placed = new Building(player, quartersTemplate, 16, 16);
      placed.place();
      assertSteadyTransform(
          interpolator,
          placed,
          UnitGrid.coordinateFromGrid(16),
          UnitGrid.coordinateFromGrid(16),
          placed.getPositionZ(),
          0f);
    }
  }

  @Test
  void interpolatesLinearlyAndWrapsShortestAngleAcrossPi() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    try (TransformInterpolator interpolator = new TransformInterpolator(world)) {
      float startX = UnitGrid.coordinateFromGrid(16);
      float startY = UnitGrid.coordinateFromGrid(16);
      Unit unit = new Unit(player, startX, startY, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
      float startAngle = (float) Math.toRadians(170.0);
      unit.setDirection((float) Math.cos(startAngle), (float) Math.sin(startAngle));
      unit.setPositionZ(5f);
      interpolator.capture(unit);

      float endAngle = (float) Math.toRadians(-170.0);
      unit.setPosition(startX + 2f, startY - 1f);
      unit.setPositionZ(7f);
      unit.setDirection((float) Math.cos(endAngle), (float) Math.sin(endAngle));

      assertEquals(startX + 1f, interpolator.getPositionX(unit, 0.5f), 1e-5f);
      assertEquals(startY - 0.5f, interpolator.getPositionY(unit, 0.5f), 1e-5f);
      assertEquals(6f, interpolator.getPositionZ(unit, 0.5f), 1e-5f);
      assertEquals((float) Math.PI, Math.abs(interpolator.getAngle(unit, 0.5f)), 1e-4f);
    }
  }

  @Test
  void snapsWhenDeltaExceedsTeleportThreshold() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    try (TransformInterpolator interpolator = new TransformInterpolator(world)) {
      float startX = UnitGrid.coordinateFromGrid(16);
      float startY = UnitGrid.coordinateFromGrid(16);
      Unit unit = new Unit(player, startX, startY, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
      interpolator.capture(unit);

      unit.setPosition(startX + 6f, startY + 6f);
      unit.setPositionZ(12f);

      assertEquals(startX + 6f, interpolator.getPositionX(unit, 0.25f), 1e-5f);
      assertEquals(startY + 6f, interpolator.getPositionY(unit, 0.25f), 1e-5f);
      assertEquals(12f, interpolator.getPositionZ(unit, 0.25f), 1e-5f);
    }
  }

  @Test
  void computesAlphaFromClockAndPausedSpeedAndResetsOnTick() {
    World world = createWorld();
    AtomicLong clock = new AtomicLong(1_000_000_000L);
    long tickNanos = (long) (AnimationManager.ANIMATION_SECONDS_PER_TICK * 1_000_000_000L);
    try (TransformInterpolator interpolator = new TransformInterpolator(world, clock::get)) {
      assertEquals(0f, interpolator.getAlpha(), 1e-6f);

      clock.addAndGet(tickNanos / 2);
      assertEquals(0.5f, interpolator.getAlpha(), 1e-3f);

      clock.addAndGet(tickNanos);
      assertEquals(1.0f, interpolator.getAlpha(), 1e-6f);

      world.tick();
      assertEquals(0f, interpolator.getAlpha(), 1e-6f);

      world.getPlayers().getFirst().setPreferredGamespeed(GameSpeed.PAUSE);
      clock.addAndGet(tickNanos / 4);
      assertEquals(1.0f, interpolator.getAlpha(), 1e-6f);
    }
  }

  @Test
  void removesUnregisteredAndClosedModelsWithoutLeakingListener() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    AtomicLong clock = new AtomicLong(10_000_000L);
    TransformInterpolator interpolator = new TransformInterpolator(world, clock::get);

    float startX = UnitGrid.coordinateFromGrid(16);
    float startY = UnitGrid.coordinateFromGrid(16);
    Unit unit = new Unit(player, startX, startY, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    interpolator.capture(unit);
    unit.setPosition(startX + 2f, startY);
    assertEquals(startX + 1f, interpolator.getPositionX(unit, 0.5f), 1e-5f);

    // Explicit remove resets baseline on next lookup.
    interpolator.remove(unit);
    assertEquals(startX + 2f, interpolator.getPositionX(unit, 0.5f), 1e-5f);

    // Unregistered models are pruned automatically on world.tick().
    unit.removeNow();
    world.tick();
    unit.setPosition(startX + 4f, startY);
    assertEquals(startX + 4f, interpolator.getPositionX(unit, 0.5f), 1e-5f);

    // Closing unregisters the TickListener cleanly and is idempotent.
    clock.addAndGet(5_000_000L);
    float alphaBeforeClose = interpolator.getAlpha();
    assertTrue(alphaBeforeClose > 0f);
    interpolator.close();
    interpolator.close();
    clock.addAndGet(5_000_000L);
    world.tick();
    assertTrue(interpolator.getAlpha() > alphaBeforeClose);
  }
}
