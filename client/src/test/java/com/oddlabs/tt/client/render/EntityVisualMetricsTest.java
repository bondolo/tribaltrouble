package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.RockSupply;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies {@link EntityVisualMetrics} building/unit metrics, shadow resolution, selection bounds, and fragment
/// hashing.
@NullMarked
final class EntityVisualMetricsTest {

  private static World createWorld() {
    return TestWorlds.flatSinglePlayer(64);
  }

  @Test
  void resolvesBuildingMetricsForAllTribesAndBuildStages() {
    for (Tribe tribe : Tribe.values()) {
      for (BuildingType type : BuildingType.values()) {
        var metrics = EntityVisualMetrics.building(tribe, type);
        assertTrue(metrics.shadowDiameter() > 0f);
        assertTrue(metrics.smokeRadius() > 0f);
        assertTrue(metrics.smokeHeight() > 0f);
        assertEquals(type == BuildingType.TOWER ? 20 : 30, metrics.numFragments());
        for (Building.BuildStage stage : Building.BuildStage.values()) {
          assertTrue(metrics.selectionRadius(stage) > 0f);
          assertTrue(metrics.selectionHeight(stage) > 0f);
        }
        assertEquals(metrics.builtSelectionRadius(), metrics.selectionRadius(Building.BuildStage.UNPLACED));
        assertEquals(metrics.builtSelectionHeight(), metrics.selectionHeight(Building.BuildStage.UNPLACED));
        if (type == BuildingType.ARMORY) {
          assertTrue(metrics.chimneyOffset().lengthSquared() > 0f);
        }
      }
    }
  }

  @Test
  void resolvesUnitMetricsForAllTribesAndTypes() {
    for (Tribe tribe : Tribe.values()) {
      for (UnitType type : UnitType.values()) {
        var metrics = EntityVisualMetrics.unit(tribe, type);
        assertTrue(metrics.shadowDiameter() > 0f);
        assertTrue(metrics.selectionRadius() > 0f);
        assertTrue(metrics.selectionHeight() > 0f);
        assertTrue(metrics.stunOffset().z() > 0f);
      }
    }
  }

  @Test
  void resolvesShadowMetricsAcrossModelsAndScenery() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    Unit peon =
        new Unit(
            player,
            UnitGrid.coordinateFromGrid(10),
            UnitGrid.coordinateFromGrid(10),
            null,
            player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    assertEquals(1.6f, EntityVisualMetrics.shadowDiameter(peon));
    assertEquals(EntityVisualMetrics.DEFAULT_SHADOW_OPACITY, EntityVisualMetrics.shadowOpacity(peon));
    assertEquals(EntityVisualMetrics.DEFAULT_SHADOW_VERTICAL_CENTER, EntityVisualMetrics.shadowVerticalCenter(peon));

    Building quarters = new Building(player, player.getTribeInfo().getBuildingTemplate(BuildingType.QUARTERS), 20, 20);
    assertEquals(22f, EntityVisualMetrics.shadowDiameter(quarters));
    assertEquals(0.0f, EntityVisualMetrics.shadowOpacity(quarters));
    quarters.place();
    assertEquals(0.0f, EntityVisualMetrics.shadowOpacity(quarters));
    quarters.repair((quarters.getTemplate().getMaxHitPoints() / 2) + 2);
    assertEquals(0.0f, EntityVisualMetrics.shadowOpacity(quarters));
    quarters.repair(quarters.getTemplate().getMaxHitPoints());
    assertEquals(EntityVisualMetrics.DEFAULT_SHADOW_OPACITY, EntityVisualMetrics.shadowOpacity(quarters));

    List<FixedBounds> bounds = List.of(FixedBounds.EMPTY);
    CaptiveScenery captive =
        new CaptiveScenery(world, 8f, 8f, 1f, 0f, Tribe.NATIVES, UnitType.PEON, bounds, false, null);
    GodScenery god = new GodScenery(world, 10f, 10f, 1f, 0f, Tribe.VIKINGS, bounds, false, null);
    StatueScenery largeStatue = new StatueScenery(world, 12f, 12f, 1f, 0f, 0, bounds, false, "statue");
    StatueScenery defaultStatue = new StatueScenery(world, 14f, 14f, 1f, 0f, 3, bounds, false, "statue");
    RallyPointScenery rally = new RallyPointScenery(world, 16f, 16f, 1f, 0f, Tribe.NATIVES, bounds);
    RockSupply rock = new RockSupply(world, 5, 5, 10f, 10f, false);
    IronSupply iron = new IronSupply(world, 6, 6, 12f, 12f, false);

    assertEquals(1.6f, EntityVisualMetrics.shadowDiameter(captive));
    assertEquals(EntityVisualMetrics.GOD_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(god));
    assertEquals(EntityVisualMetrics.LARGE_STATUE_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(largeStatue));
    assertEquals(EntityVisualMetrics.DEFAULT_STATUE_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(defaultStatue));
    assertEquals(0f, EntityVisualMetrics.shadowDiameter(rally));
    assertEquals(EntityVisualMetrics.SUPPLY_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(rock));
    assertEquals(EntityVisualMetrics.DEFAULT_SHADOW_OPACITY, EntityVisualMetrics.shadowOpacity(rock));
    assertEquals(EntityVisualMetrics.ROCK_SHADOW_VERTICAL_CENTER, EntityVisualMetrics.shadowVerticalCenter(rock));
    assertEquals(EntityVisualMetrics.SUPPLY_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(iron));
    assertEquals(EntityVisualMetrics.DEFAULT_SHADOW_OPACITY, EntityVisualMetrics.shadowOpacity(iron));
    assertEquals(EntityVisualMetrics.IRON_SHADOW_VERTICAL_CENTER, EntityVisualMetrics.shadowVerticalCenter(iron));

    while (!rock.isEmpty()) {
      rock.hit();
    }
    while (!iron.isEmpty()) {
      iron.hit();
    }
    assertEquals(EntityVisualMetrics.SUPPLY_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(rock));
    assertEquals(0.0f, EntityVisualMetrics.shadowOpacity(rock));
    assertEquals(EntityVisualMetrics.SUPPLY_SHADOW_DIAMETER, EntityVisualMetrics.shadowDiameter(iron));
    assertEquals(0.0f, EntityVisualMetrics.shadowOpacity(iron));
  }

  @Test
  void computesDeterministicSupplyFragmentIndexInBounds() {
    World worldA = createWorld();
    World worldB = createWorld();
    for (int gx = 0; gx < 10; gx++) {
      for (int gy = 0; gy < 10; gy++) {
        RockSupply rockA =
            new RockSupply(worldA, gx, gy, UnitGrid.coordinateFromGrid(gx), UnitGrid.coordinateFromGrid(gy), false);
        RockSupply rockB =
            new RockSupply(worldB, gx, gy, UnitGrid.coordinateFromGrid(gx), UnitGrid.coordinateFromGrid(gy), false);
        int idxA = EntityVisualMetrics.supplyFragmentIndex(rockA);
        int idxB = EntityVisualMetrics.supplyFragmentIndex(rockB);
        assertEquals(idxA, idxB);
        assertTrue(idxA >= 0 && idxA < EntityVisualMetrics.SUPPLY_FRAGMENT_COUNT);
      }
    }
  }

  @Test
  void resolvesTreeShadowMetricsForAllTypes() {
    for (AbstractTreeGroup.TreeType type : AbstractTreeGroup.TreeType.values()) {
      var metrics = EntityVisualMetrics.tree(type);
      assertTrue(metrics.shadowDiameter() > 0f);
      assertTrue(metrics.shadowOpacity() > 0f);
      assertTrue(metrics.shadowVerticalCenter() > 0f);
    }
    assertEquals(
        new EntityVisualMetrics.TreeMetrics(16.0f, 0.50f, 0.6f),
        EntityVisualMetrics.tree(AbstractTreeGroup.TreeType.JUNGLE));
    assertEquals(
        new EntityVisualMetrics.TreeMetrics(20.0f, 0.30f, 1.0f),
        EntityVisualMetrics.tree(AbstractTreeGroup.TreeType.PALM));
    assertEquals(
        new EntityVisualMetrics.TreeMetrics(20.0f, 0.50f, 0.6f),
        EntityVisualMetrics.tree(AbstractTreeGroup.TreeType.OAK));
    assertEquals(
        new EntityVisualMetrics.TreeMetrics(12.0f, 0.60f, 0.3f),
        EntityVisualMetrics.tree(AbstractTreeGroup.TreeType.PINE));
  }
}
