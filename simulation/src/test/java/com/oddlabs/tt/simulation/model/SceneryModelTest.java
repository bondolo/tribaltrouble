package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.NotificationListener;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies transform stability and removal notifications on {@link SceneryModel}.
@NullMarked
final class SceneryModelTest {
  private static World createWorld(NotificationListener listener) {
    return TestWorlds.flatTwoPlayer(64, listener);
  }

  private static List<FixedBounds> createUnitBounds() {
    return Collections.nCopies(6, FixedBounds.EMPTY);
  }

  private static void assertSteadyTransform(
      SceneryModel model, float expectedX, float expectedY, float expectedZ, float expectedDirX, float expectedDirY) {
    assertEquals(expectedX, model.getPositionX(), 1e-5f);
    assertEquals(expectedY, model.getPositionY(), 1e-5f);
    assertEquals(expectedZ, model.getPositionZ(), 1e-5f);
    assertEquals(expectedDirX, model.getDirectionX(), 1e-5f);
    assertEquals(expectedDirY, model.getDirectionY(), 1e-5f);
  }

  @Test
  void sceneryModelsStaySteadyAcrossWorldTicks() {
    World world = createWorld(NotificationListener.EMPTY);
    List<FixedBounds> bounds = createUnitBounds();
    CaptiveScenery westFacing =
        new CaptiveScenery(world, 16f, 24f, -1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, "captive");
    CaptiveScenery southFacing =
        new CaptiveScenery(world, 20f, 28f, 0f, -1f, Tribe.NATIVES, UnitType.PEON, bounds, false, "captive");
    GodScenery god = new GodScenery(world, 24f, 24f, 1f, 0f, Tribe.VIKINGS, bounds, false, "god");

    assertSteadyTransform(westFacing, 16f, 24f, 5f, -1f, 0f);
    assertSteadyTransform(southFacing, 20f, 28f, 5f, 0f, -1f);
    assertSteadyTransform(god, 24f, 24f, 5f, 1f, 0f);

    for (int i = 0; i < 10; i++) {
      world.tick();
      assertSteadyTransform(westFacing, 16f, 24f, 5f, -1f, 0f);
      assertSteadyTransform(southFacing, 20f, 28f, 5f, 0f, -1f);
      assertSteadyTransform(god, 24f, 24f, 5f, 1f, 0f);
    }
  }

  @Test
  void statueAndRallyRetainPositionAndDirection() {
    World world = createWorld(NotificationListener.EMPTY);
    List<FixedBounds> bounds = List.of(FixedBounds.EMPTY);
    StatueScenery statue = new StatueScenery(world, 32f, 40f, 0f, 1f, 0, bounds, false, "statue");
    RallyPointScenery rally = new RallyPointScenery(world, 12f, 14f, -1f, 0f, Tribe.NATIVES, bounds);

    assertSteadyTransform(statue, 32f, 40f, 5f, 0f, 1f);
    assertSteadyTransform(rally, 12f, 14f, 5f, -1f, 0f);
  }

  @Test
  void removingSceneryFiresOnModelRemovedAndFreesOccupation() {
    List<Model> removed = new ArrayList<>();
    World world =
        createWorld(
            new NotificationListener() {
              @Override
              public void onModelRemoved(Model model) {
                removed.add(model);
              }
            });
    CaptiveScenery captive =
        new CaptiveScenery(world, 16f, 16f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, createUnitBounds(), true, "captive");

    assertTrue(captive.isRegistered());
    assertTrue(world.getUnitGrid().isGridOccupied(captive.getGridX(), captive.getGridY()));

    captive.remove();

    assertFalse(captive.isRegistered());
    assertFalse(world.getUnitGrid().isGridOccupied(captive.getGridX(), captive.getGridY()));
    assertEquals(List.of(captive), removed);
  }
}
