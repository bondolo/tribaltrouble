package com.oddlabs.tt.scenery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup.TreeType;
import com.oddlabs.tt.simulation.landscape.NotificationListener;
import com.oddlabs.tt.simulation.landscape.PlantLocation;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.RockSupply;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.Supply;
import com.oddlabs.tt.simulation.model.Target;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/// Verifies persistent shadow stamping, clearing, neighbor re-stamping, and GPU region uploads without OpenGL.
@NullMarked
final class PersistentShadowMapTest {
  private static final int GRID_SIZE = 64;
  private static final int CHANNELS = 2;

  private record Upload(int x, int y, int width, int height, float[] subPixels) {}

  @SuppressWarnings("unchecked")
  private static List<PlantLocation>[] emptyPlants() {
    return new List[0];
  }

  @SuppressWarnings("unchecked")
  private static List<PlantLocation>[] singlePlant(float x, float y) {
    return new List[] {List.of(new PlantLocation(x, y))};
  }

  private static void deplete(Supply supply) {
    while (!supply.isEmpty()) {
      supply.hit();
    }
    assertTrue(supply.isEmpty());
  }

  private static void hitOnce(Supply supply) {
    int hitsPerHarvest = supply.getWorld().getRules().supplies().hitsPerHarvest();
    for (int i = 0; i < hitsPerHarvest; i++) {
      supply.hit();
    }
  }

  private static void assertAllZeroInChannel(PersistentShadowMap shadowMap, int channel) {
    for (int py = 0; py < PersistentShadowMap.RESOLUTION; py++) {
      for (int px = 0; px < PersistentShadowMap.RESOLUTION; px++) {
        float val = shadowMap.getPixel(px, py, channel);
        assertEquals(0.0f, val, "Expected zero shadow at (" + px + ", " + py + ") channel " + channel);
      }
    }
  }

  private static void assertUploadedMatchesMapAndZeroInChannel(
      PersistentShadowMap shadowMap, Upload upload, int channel) {
    for (int dy = 0; dy < upload.height(); dy++) {
      for (int dx = 0; dx < upload.width(); dx++) {
        int px = upload.x() + dx;
        int py = upload.y() + dy;
        float uploaded = upload.subPixels()[(dy * upload.width() + dx) * CHANNELS + channel];
        float stored = shadowMap.getPixel(px, py, channel);
        assertEquals(stored, uploaded, "Uploaded sub-pixel mismatch at (" + px + ", " + py + ")");
        assertEquals(0.0f, uploaded, "Expected cleared uploaded pixel at (" + px + ", " + py + ")");
      }
    }
  }

  private static float maxInChannel(PersistentShadowMap shadowMap, int channel) {
    float max = 0.0f;
    for (int py = 0; py < PersistentShadowMap.RESOLUTION; py++) {
      for (int px = 0; px < PersistentShadowMap.RESOLUTION; px++) {
        float val = shadowMap.getPixel(px, py, channel);
        if (val > max) {
          max = val;
        }
      }
    }
    return max;
  }

  @Test
  void getTextureThrowsInHeadlessMode() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    try (PersistentShadowMap shadowMap = new PersistentShadowMap(world, emptyPlants(), (_, _, _, _, _) -> {})) {
      assertThrows(IllegalStateException.class, shadowMap::getTexture);
    }
  }

  @Test
  void clearsDepletedRockSupplyShadow() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    int gx = 32;
    int gy = 32;
    float x = UnitGrid.coordinateFromGrid(gx);
    float y = UnitGrid.coordinateFromGrid(gy);
    RockSupply rock = new RockSupply(world, gx, gy, x, y, false);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      assertTrue(
          shadowMap.getPixel(shadowMap.worldToTexel(x), shadowMap.worldToTexel(y), PersistentShadowMap.CHAN_STATIC)
              > 0.0f);

      deplete(rock);
      shadowMap.onStaticModelRemoved(rock);

      assertEquals(1, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.getFirst(), PersistentShadowMap.CHAN_STATIC);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
    }
  }

  @Test
  void clearsDepletedIronSupplyShadow() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    int gx = 32;
    int gy = 32;
    float x = UnitGrid.coordinateFromGrid(gx);
    float y = UnitGrid.coordinateFromGrid(gy);
    IronSupply iron = new IronSupply(world, gx, gy, x, y, false);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      assertTrue(
          shadowMap.getPixel(shadowMap.worldToTexel(x), shadowMap.worldToTexel(y), PersistentShadowMap.CHAN_STATIC)
              > 0.0f);

      deplete(iron);
      shadowMap.onStaticModelRemoved(iron);

      assertEquals(1, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.getFirst(), PersistentShadowMap.CHAN_STATIC);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
    }
  }

  @ParameterizedTest
  @EnumSource(TreeType.class)
  void clearsFelledTreeShadowForEveryTreeType(TreeType treeType) {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    float x = UnitGrid.coordinateFromGrid(32);
    float y = UnitGrid.coordinateFromGrid(32);
    TreeSupply tree = world.getTreeRoot().spawnTree(world, treeType, x, y);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      assertTrue(
          shadowMap.getPixel(shadowMap.worldToTexel(x), shadowMap.worldToTexel(y), PersistentShadowMap.CHAN_SWAY)
              > 0.0f);

      deplete(tree);
      shadowMap.onTreeFelled(tree);

      assertEquals(1, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.getFirst(), PersistentShadowMap.CHAN_SWAY);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_SWAY);
    }
  }

  @Test
  void fellingOverlappingTreePreservesNeighborThenClearsAll() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    float x1 = UnitGrid.coordinateFromGrid(30);
    float y1 = UnitGrid.coordinateFromGrid(32);
    float x2 = UnitGrid.coordinateFromGrid(34);
    float y2 = UnitGrid.coordinateFromGrid(32);
    TreeSupply tree1 = world.getTreeRoot().spawnTree(world, TreeType.OAK, x1, y1);
    TreeSupply tree2 = world.getTreeRoot().spawnTree(world, TreeType.OAK, x2, y2);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      int tx2 = shadowMap.worldToTexel(x2);
      int ty2 = shadowMap.worldToTexel(y2);
      assertTrue(shadowMap.getPixel(tx2, ty2, PersistentShadowMap.CHAN_SWAY) > 0.0f);

      deplete(tree1);
      shadowMap.onTreeFelled(tree1);

      assertEquals(1, uploads.size());
      assertTrue(shadowMap.getPixel(tx2, ty2, PersistentShadowMap.CHAN_SWAY) > 0.0f);

      deplete(tree2);
      shadowMap.onTreeFelled(tree2);

      assertEquals(2, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.get(1), PersistentShadowMap.CHAN_SWAY);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_SWAY);
    }
  }

  @Test
  void removingRockPreservesFullShadowOfPartiallyHarvestedIronNeighbor() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    int gx1 = 30;
    int gy1 = 32;
    int gx2 = 32;
    int gy2 = 32;
    float x1 = UnitGrid.coordinateFromGrid(gx1);
    float y1 = UnitGrid.coordinateFromGrid(gy1);
    float x2 = UnitGrid.coordinateFromGrid(gx2);
    float y2 = UnitGrid.coordinateFromGrid(gy2);

    RockSupply rock = new RockSupply(world, gx1, gy1, x1, y1, false);
    IronSupply iron = new IronSupply(world, gx2, gy2, x2, y2, false);

    float isolatedIronMax;
    try (PersistentShadowMap isolated = new PersistentShadowMap(world, emptyPlants(), (_, _, _, _, _) -> {})) {
      rock.remove();
      isolated.onStaticModelRemoved(rock);
      isolatedIronMax = maxInChannel(isolated, PersistentShadowMap.CHAN_STATIC);
    }

    World world2 = TestWorlds.flatSinglePlayer(GRID_SIZE);
    RockSupply rock2 = new RockSupply(world2, gx1, gy1, x1, y1, false);
    IronSupply iron2 = new IronSupply(world2, gx2, gy2, x2, y2, false);
    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world2, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      // Harvest iron2 down to 1 remaining supply so ratio-based scaling would shrink/dim it if still present.
      for (int i = 0; i < 9; i++) {
        hitOnce(iron2);
      }
      assertFalse(iron2.isEmpty());

      deplete(rock2);
      shadowMap.onStaticModelRemoved(rock2);

      assertEquals(1, uploads.size());
      float remainingMax = maxInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
      assertEquals(isolatedIronMax, remainingMax, 1e-5f);

      hitOnce(iron2);
      assertTrue(iron2.isEmpty());
      shadowMap.onStaticModelRemoved(iron2);

      assertEquals(2, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.get(1), PersistentShadowMap.CHAN_STATIC);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
    }
  }

  @Test
  void removingRockPreservesUnderlyingPlantShadowAndClearsBoulderShadow() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    int gx = 32;
    int gy = 32;
    float x = UnitGrid.coordinateFromGrid(gx);
    float y = UnitGrid.coordinateFromGrid(gy);
    RockSupply rock = new RockSupply(world, gx, gy, x, y, false);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, singlePlant(x, y), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      int farPx = shadowMap.worldToTexel(x + 2.5f);
      int centerPy = shadowMap.worldToTexel(y);
      int centerPx = shadowMap.worldToTexel(x);
      assertTrue(shadowMap.getPixel(farPx, centerPy, PersistentShadowMap.CHAN_STATIC) > 0.0f);

      deplete(rock);
      shadowMap.onStaticModelRemoved(rock);

      assertEquals(1, uploads.size());
      assertEquals(0.0f, shadowMap.getPixel(farPx, centerPy, PersistentShadowMap.CHAN_STATIC));
      assertTrue(shadowMap.getPixel(centerPx, centerPy, PersistentShadowMap.CHAN_STATIC) > 0.0f);
    }
  }

  @Test
  void worldNotificationsWireTreeRespawnAndFullHarvestClearing() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    float x = UnitGrid.coordinateFromGrid(32);
    float y = UnitGrid.coordinateFromGrid(32);
    TreeSupply tree = world.getTreeRoot().spawnTree(world, TreeType.PINE, x, y);
    RockSupply rock =
        new RockSupply(world, 20, 20, UnitGrid.coordinateFromGrid(20), UnitGrid.coordinateFromGrid(20), false);
    IronSupply iron =
        new IronSupply(world, 44, 44, UnitGrid.coordinateFromGrid(44), UnitGrid.coordinateFromGrid(44), false);

    AtomicReference<PersistentShadowMap> mapRef = new AtomicReference<>();
    AtomicBoolean respawnSawNonEmptyTree = new AtomicBoolean(false);
    List<Upload> uploads = new ArrayList<>();

    world.setNotificationListener(
        new NotificationListener() {
          @Override
          public void treeFelled(TreeSupply felled) {
            mapRef.get().onTreeFelled(felled);
          }

          @Override
          public void onModelRemoved(Model model) {
            mapRef.get().onStaticModelRemoved(model);
          }

          @Override
          public void registerTarget(Target target) {
            if (target instanceof TreeSupply registered) {
              respawnSawNonEmptyTree.set(!registered.isEmpty());
              mapRef.get().onTreeSpawned(registered);
            }
          }
        });

    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      mapRef.set(shadowMap);

      deplete(rock);
      deplete(iron);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      deplete(tree);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_SWAY);

      tree.respawn();
      assertTrue(respawnSawNonEmptyTree.get(), "TreeSupply.respawn() must reset supplies before notifying listeners");
      assertTrue(
          shadowMap.getPixel(shadowMap.worldToTexel(x), shadowMap.worldToTexel(y), PersistentShadowMap.CHAN_SWAY)
              > 0.0f);

      deplete(tree);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_SWAY);
      assertEquals(5, uploads.size());
    }
  }

  @Test
  void sceneryModelIsNotStampedOnBakeAddOrNeighborRemoval() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    float x = UnitGrid.coordinateFromGrid(32);
    float y = UnitGrid.coordinateFromGrid(32);
    List<FixedBounds> bounds = List.of(FixedBounds.EMPTY);
    StatueScenery statue = new StatueScenery(world, x, y, 1f, 0f, 0, bounds, false, "statue");
    assertTrue(EntityVisualMetrics.shadowDiameter(statue) > 0f);

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      shadowMap.onStaticModelAdded(statue);
      assertEquals(0, uploads.size());
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      shadowMap.onStaticModelRemoved(statue);
      assertEquals(0, uploads.size());
    }

    World worldWithNeighbor = TestWorlds.flatSinglePlayer(GRID_SIZE);
    new StatueScenery(worldWithNeighbor, x, y, 1f, 0f, 0, bounds, false, "statue");
    int rockGx = 33;
    int rockGy = 32;
    RockSupply rock =
        new RockSupply(
            worldWithNeighbor,
            rockGx,
            rockGy,
            UnitGrid.coordinateFromGrid(rockGx),
            UnitGrid.coordinateFromGrid(rockGy),
            false);

    List<Upload> neighborUploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            worldWithNeighbor,
            emptyPlants(),
            (ux, uy, w, h, data) -> neighborUploads.add(new Upload(ux, uy, w, h, data)))) {
      deplete(rock);
      shadowMap.onStaticModelRemoved(rock);

      assertEquals(1, neighborUploads.size());
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
    }
  }

  @Test
  void buildingShadowStampsWhenBuiltAndClearsOnRemoval() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    Player player = world.getPlayers().getFirst();
    Building quarters = new Building(player, player.getTribeInfo().getBuildingTemplate(BuildingType.QUARTERS), 32, 32);
    quarters.place();

    List<Upload> uploads = new ArrayList<>();
    try (PersistentShadowMap shadowMap =
        new PersistentShadowMap(
            world, emptyPlants(), (ux, uy, w, h, data) -> uploads.add(new Upload(ux, uy, w, h, data)))) {
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      shadowMap.onStaticModelAdded(quarters);
      assertEquals(0, uploads.size());
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      quarters.repair((quarters.getTemplate().getMaxHitPoints() / 2) + 2);
      assertEquals(Building.BuildStage.HALFBUILT, quarters.getBuildStage());
      shadowMap.onStaticModelAdded(quarters);
      assertEquals(0, uploads.size());
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);

      quarters.repair(quarters.getTemplate().getMaxHitPoints());
      shadowMap.onStaticModelAdded(quarters);
      assertEquals(1, uploads.size());
      int tx = shadowMap.worldToTexel(quarters.getPositionX());
      int ty = shadowMap.worldToTexel(quarters.getPositionY());
      assertTrue(shadowMap.getPixel(tx, ty, PersistentShadowMap.CHAN_STATIC) > 0.0f);

      quarters.remove();
      shadowMap.onStaticModelRemoved(quarters);
      assertEquals(2, uploads.size());
      assertUploadedMatchesMapAndZeroInChannel(shadowMap, uploads.get(1), PersistentShadowMap.CHAN_STATIC);
      assertAllZeroInChannel(shadowMap, PersistentShadowMap.CHAN_STATIC);
    }
  }
}
