package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies animation playback, phase initialization, wrap rules, and expiration in {@link SceneryVisualModel}.
@NullMarked
final class SceneryVisualModelTest {
  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(64);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos =
        List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"), new PlayerInfo(1, Tribe.NATIVES, "Other"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static BoundingBox[] createUnitBounds() {
    BoundingBox[] bounds = new BoundingBox[UnitAnimation.values().length];
    for (int i = 0; i < bounds.length; i++) {
      bounds[i] = new BoundingBox();
    }
    return bounds;
  }

  @Test
  void captiveAnimationHasDeterministicPhaseAdvancesAndWrapsAtOne() {
    World world = createWorld();
    BoundingBox[] bounds = createUnitBounds();
    CaptiveScenery captiveA =
        new CaptiveScenery(world, 16f, 24f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, "captive");
    CaptiveScenery captiveACopy =
        new CaptiveScenery(world, 16f, 24f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, "captive");
    CaptiveScenery captiveB =
        new CaptiveScenery(world, 20f, 24f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, "captive");

    try (SceneryVisualModel vmA = new SceneryVisualModel(captiveA);
        SceneryVisualModel vmACopy = new SceneryVisualModel(captiveACopy);
        SceneryVisualModel vmB = new SceneryVisualModel(captiveB)) {
      assertEquals(UnitAnimation.THROWING.ordinal(), vmA.getAnimation());
      float initial = vmA.getAnimationTicks();
      assertTrue(initial >= 0f && initial < 1f);
      assertEquals(initial, vmACopy.getAnimationTicks(), 1e-6f);
      assertNotEquals(initial, vmB.getAnimationTicks());

      float dt = 0.5f;
      vmA.update(dt);
      float afterFirst = initial + dt / 2.5f;
      assertEquals(afterFirst, vmA.getAnimationTicks(), 1e-6f);

      vmA.update(2.5f);
      assertEquals(0f, vmA.getAnimationTicks(), 1e-6f);
    }
  }

  @Test
  void godAnimationAdvancesWithoutWrapping() {
    World world = createWorld();
    GodScenery god = new GodScenery(world, 32f, 32f, 1f, 0f, Tribe.VIKINGS, createUnitBounds(), false, "god");

    try (SceneryVisualModel vm = new SceneryVisualModel(god)) {
      assertEquals(UnitAnimation.THOR.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);

      vm.update(2.5f);
      assertEquals(1.0f, vm.getAnimationTicks(), 1e-6f);

      vm.update(1.25f);
      assertEquals(1.5f, vm.getAnimationTicks(), 1e-6f);
    }
  }

  @Test
  void staticSceneryRemainsAtZeroAnimationTicksAndExpiresOnRemove() {
    World world = createWorld();
    BoundingBox[] bounds = {new BoundingBox()};
    StatueScenery statue = new StatueScenery(world, 12f, 12f, 1f, 0f, 0, bounds, false, "statue");
    RallyPointScenery rally = new RallyPointScenery(world, 14f, 14f, 1f, 0f, Tribe.NATIVES, bounds);

    try (SceneryVisualModel statueVm = new SceneryVisualModel(statue);
        SceneryVisualModel rallyVm = new SceneryVisualModel(rally)) {
      assertEquals(0, statueVm.getAnimation());
      assertEquals(0, rallyVm.getAnimation());

      statueVm.update(1.0f);
      rallyVm.update(1.0f);
      assertEquals(0f, statueVm.getAnimationTicks(), 1e-6f);
      assertEquals(0f, rallyVm.getAnimationTicks(), 1e-6f);

      assertFalse(statueVm.isExpired());
      statue.remove();
      assertTrue(statueVm.isExpired());
    }
  }
}
