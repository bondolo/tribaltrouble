package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.TextureKey;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.NotificationListener;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.TowerMount;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies animation clip selection, action epoch resets, and corpse Z-sinking in {@link UnitVisualModel}.
@NullMarked
final class UnitVisualModelTest {
  private static World createWorld() {
    return createWorld(GameSpeed.NORMAL);
  }

  private static World createWorld(GameSpeed initialGameSpeed) {
    Landscape landscape = FlatLandscape.create(64);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos =
        List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"), new PlayerInfo(1, Tribe.NATIVES, "Enemy"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors), initialGameSpeed);
  }

  private static UnitVisualModel createVisualModel(Unit unit) {
    return new UnitVisualModel(unit, null, null, new TextureKey[] {new TextureKey(0)});
  }

  @Test
  void mapsPosesAndResetsOnlyOnPoseChangeOrNewActionEpoch() {
    World world = createWorld();
    Player player = world.getPlayers().getFirst();
    Unit unit =
        new Unit(
            player,
            UnitGrid.coordinateFromGrid(12),
            UnitGrid.coordinateFromGrid(12),
            null,
            player.getTribeInfo().getUnitTemplate(UnitType.PEON));

    try (UnitVisualModel vm = createVisualModel(unit)) {
      assertEquals(UnitAnimation.IDLING.ordinal(), vm.getAnimation());
      vm.update(1.0f);
      float afterIdle = vm.getAnimationTicks();
      assertEquals(UnitVisualModel.IDLE_SPEED, afterIdle, 1e-6f);

      unit.setPose(Unit.Pose.IDLE);
      vm.update(1.0f);
      assertEquals(afterIdle + UnitVisualModel.IDLE_SPEED, vm.getAnimationTicks(), 1e-6f);

      unit.setPose(Unit.Pose.MOVING);
      assertEquals(UnitAnimation.MOVING.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
      vm.update(0.5f);
      assertEquals(0.5f * unit.getMetersPerSecond(), vm.getAnimationTicks(), 1e-5f);

      unit.startAction(Unit.Pose.ACTING, 2f);
      assertEquals(UnitAnimation.THROWING.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
      vm.update(0.5f);
      assertEquals(0.25f, vm.getAnimationTicks(), 1e-6f);

      // Consecutive action with same pose still resets clip ticks via actionEpoch
      unit.startAction(Unit.Pose.ACTING, 2f);
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
      vm.update(1.0f);
      assertEquals(0.5f, vm.getAnimationTicks(), 1e-6f);

      unit.startAction(Unit.Pose.CASTING, 3f);
      assertEquals(UnitAnimation.MAGIC.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
      vm.update(1.5f);
      assertEquals(0.5f, vm.getAnimationTicks(), 1e-6f);
    }
  }

  @Test
  void deathAnimationAndCorpseSinkProgressInClient() {
    World world = createWorld();
    Player viking = world.getPlayers().get(0);
    Player enemy = world.getPlayers().get(1);
    Unit unit =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(14),
            UnitGrid.coordinateFromGrid(14),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));

    try (UnitVisualModel vm = createVisualModel(unit)) {
      unit.hit(100, 1f, 0f, enemy);
      assertTrue(unit.isDead());
      assertEquals(UnitAnimation.DYING.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
      assertEquals(0f, vm.getDeathOffsetZ(), 1e-6f);

      vm.update(3.0f);
      assertEquals(1.0f, vm.getAnimationTicks(), 1e-6f);
      assertEquals(0f, vm.getDeathOffsetZ(), 1e-6f);

      vm.update(1.0f);
      assertEquals(0f, vm.getDeathOffsetZ(), 1e-6f);
      assertEquals(0f, vm.getVisualOffsetZ(), 1e-6f);

      vm.update(30.0f);
      assertEquals(-1.5f, vm.getDeathOffsetZ(), 1e-5f);
      assertEquals(-1.5f, vm.getVisualOffsetZ(), 1e-5f);

      vm.update(30.0f);
      assertEquals(-3.0f, vm.getDeathOffsetZ(), 1e-5f);

      vm.update(10.0f);
      assertEquals(-3.0f, vm.getDeathOffsetZ(), 1e-5f);
    }
  }

  @Test
  void syncsElapsedDeathProgressWhenVisualModelCreatedLate() {
    World world = createWorld();
    Player viking = world.getPlayers().get(0);
    Player enemy = world.getPlayers().get(1);
    Unit unit =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(16),
            UnitGrid.coordinateFromGrid(16),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));

    unit.hit(100, 1f, 0f, enemy);
    for (int i = 0; i < 68; i++) {
      unit.doAnimate(0.5f);
    }
    assertEquals(34f, unit.getDeathElapsedTime(), 1e-4f);

    try (UnitVisualModel vm = createVisualModel(unit)) {
      assertEquals(UnitAnimation.DYING.ordinal(), vm.getAnimation());
      assertTrue(vm.getAnimationTicks() >= 1f);
      assertEquals(-1.5f, vm.getDeathOffsetZ(), 1e-4f);
    }
  }

  @Test
  void combinesTowerMountOffsetAndDeathSinkInVisualOffsetZ() {
    World world = createWorld();
    Player viking = world.getPlayers().get(0);
    Player enemy = world.getPlayers().get(1);
    Building tower = new Building(viking, viking.getTribeInfo().getBuildingTemplate(BuildingType.TOWER), 20, 20);
    tower.place();
    tower.repair(tower.getTemplate().getMaxHitPoints());
    Unit unit =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(18),
            UnitGrid.coordinateFromGrid(18),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));
    float mountOffsetZ = 5.25f;
    unit.mount(new TowerMount(tower, mountOffsetZ, 4f));

    try (UnitVisualModel vm = createVisualModel(unit)) {
      assertEquals(mountOffsetZ, unit.getOffsetZ(), 1e-6f);
      assertEquals(mountOffsetZ, vm.getVisualOffsetZ(), 1e-6f);

      unit.unmount();
      assertEquals(0f, unit.getOffsetZ(), 1e-6f);
      unit.hit(100, 1f, 0f, enemy);
      vm.update(UnitVisualModel.DEATH_ANIM_SECONDS + UnitVisualModel.DEATH_LYING_SECONDS + 30.0f);
      assertEquals(-1.5f, vm.getDeathOffsetZ(), 1e-5f);
      assertEquals(unit.getOffsetZ() + vm.getDeathOffsetZ(), vm.getVisualOffsetZ(), 1e-5f);
    }
  }

  @Test
  void unitRemoveNotifiesListenerAndDetachesFromVisualModelRegistry() {
    World world = createWorld();
    VisualModelRegistry registry = new VisualModelRegistry(m -> createVisualModel((Unit) m));
    AtomicReference<Model> removedModel = new AtomicReference<>();
    world.setNotificationListener(
        new NotificationListener() {
          @Override
          public void onModelRemoved(Model model) {
            removedModel.set(model);
            registry.detachOrClose(model);
          }
        });
    Player viking = world.getPlayers().getFirst();
    Unit unit =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(12),
            UnitGrid.coordinateFromGrid(12),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));
    registry.getOrCreate(unit);
    assertEquals(1, registry.activeModels().size());

    unit.remove();
    assertSame(unit, removedModel.get());
    assertTrue(registry.activeModels().isEmpty());
    registry.close();
  }

  @Test
  void carriedSupplyAndWeaponAccessoriesExpireOnUnitDeathAndBuildingEntry() {
    World world = createWorld();
    Map<SupplyType, SpriteKey> carriedSprites = Map.of(SupplyType.ROCK, new SpriteKey(1, new BoundingBox[0]));
    SpriteKey weaponSprite = new SpriteKey(2, new BoundingBox[0]);
    TextureKey[] starTextures = {new TextureKey(0)};
    VisualModelRegistry registry =
        new VisualModelRegistry(m -> new UnitVisualModel((Unit) m, carriedSprites, weaponSprite, starTextures));
    world.setNotificationListener(
        new NotificationListener() {
          @Override
          public void onModelRemoved(Model model) {
            registry.detachOrClose(model);
          }
        });
    Player viking = world.getPlayers().get(0);
    Player enemy = world.getPlayers().get(1);
    CameraState camera = new CameraState();

    // 1. Peon carrying supply dies and finishes removal -> closes cleanly without leaving detached accessory
    Unit dyingPeon =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(12),
            UnitGrid.coordinateFromGrid(12),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Objects.requireNonNull(dyingPeon.getSupplyContainer()).increaseSupply(1, SupplyType.ROCK);
    UnitVisualModel dyingVm = (UnitVisualModel) registry.getOrCreate(dyingPeon);
    CarriedResourceAccessory dyingAccessory = (CarriedResourceAccessory) dyingVm.getAccessories().getFirst();
    assertTrue(dyingAccessory.isVisible(dyingPeon, camera));
    assertFalse(dyingAccessory.isExpired());

    dyingPeon.hit(100, 1f, 0f, enemy);
    assertTrue(dyingPeon.isDead());
    assertTrue(dyingPeon.isRegistered());
    assertTrue(dyingAccessory.isVisible(dyingPeon, camera));
    assertFalse(dyingAccessory.isExpired());

    dyingPeon.remove();
    assertFalse(dyingPeon.isRegistered());
    assertFalse(dyingAccessory.isVisible(dyingPeon, camera));
    assertTrue(dyingAccessory.isExpired());
    assertTrue(dyingVm.isExpired());
    assertTrue(registry.activeModels().isEmpty());
    assertTrue(registry.detachedModels().isEmpty());

    // 2. Peon carrying supply enters a built armory -> closes cleanly without leaving detached accessory
    Building armory = new Building(viking, viking.getTribeInfo().getBuildingTemplate(BuildingType.ARMORY), 20, 20);
    armory.place();
    armory.repair(armory.getTemplate().getMaxHitPoints());
    Unit enteringPeon =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(16),
            UnitGrid.coordinateFromGrid(16),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Objects.requireNonNull(enteringPeon.getSupplyContainer()).increaseSupply(1, SupplyType.ROCK);
    UnitVisualModel enteringVm = (UnitVisualModel) registry.getOrCreate(enteringPeon);
    CarriedResourceAccessory enteringAccessory = (CarriedResourceAccessory) enteringVm.getAccessories().getFirst();
    assertTrue(enteringAccessory.isVisible(enteringPeon, camera));

    enteringPeon.enterBuilding(armory);
    assertEquals(1, armory.getSupplyContainer(SupplyType.ROCK).orElseThrow().getNumSupplies());
    assertFalse(enteringAccessory.isVisible(enteringPeon, camera));
    assertTrue(enteringAccessory.isExpired());
    assertTrue(enteringVm.isExpired());
    assertTrue(registry.activeModels().isEmpty());
    assertTrue(registry.detachedModels().isEmpty());

    // 3. Warrior weapon accessory expires on removal
    Unit warrior =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(24),
            UnitGrid.coordinateFromGrid(24),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));
    UnitVisualModel warriorVm = (UnitVisualModel) registry.getOrCreate(warrior);
    WeaponAccessory weaponAccessory = (WeaponAccessory) warriorVm.getAccessories().getFirst();
    assertTrue(weaponAccessory.isVisible(warrior, camera));
    assertFalse(weaponAccessory.isExpired());

    warrior.remove();
    assertFalse(weaponAccessory.isVisible(warrior, camera));
    assertTrue(weaponAccessory.isExpired());
    assertTrue(warriorVm.isExpired());
    assertTrue(registry.activeModels().isEmpty());
    assertTrue(registry.detachedModels().isEmpty());
    registry.close();
  }

  @Test
  void visualUpdateDtStopsWhenPausedAndFreezesMovingAnimation() {
    float normalTick = AnimationManager.ANIMATION_SECONDS_PER_TICK;
    assertEquals(0f, RenderState.computeVisualUpdateDt(10.0f, 9.98f, normalTick, true), 1e-6f);
    assertEquals(0f, RenderState.computeVisualUpdateDt(10.0f, 9.98f, 0f, false), 1e-6f);
    assertEquals(0f, RenderState.computeVisualUpdateDt(10.0f, -1f, normalTick, false), 1e-6f);
    assertEquals(0f, RenderState.computeVisualUpdateDt(-1f, 9.98f, normalTick, false), 1e-6f);
    assertEquals(0.016f, RenderState.computeVisualUpdateDt(10.016f, 10.0f, normalTick, false), 1e-6f);
    assertEquals(0.1f, RenderState.computeVisualUpdateDt(15.0f, 10.0f, normalTick, false), 1e-6f);

    World world = createWorld();
    Player viking = world.getPlayers().getFirst();
    Unit movingPeon =
        new Unit(
            viking,
            UnitGrid.coordinateFromGrid(12),
            UnitGrid.coordinateFromGrid(12),
            null,
            viking.getTribeInfo().getUnitTemplate(UnitType.PEON));
    movingPeon.setPose(Unit.Pose.MOVING);

    try (UnitVisualModel vm = createVisualModel(movingPeon)) {
      float unpausedDt = RenderState.computeVisualUpdateDt(10.1f, 10.0f, world.getSecondsPerTick(), false);
      vm.update(unpausedDt);
      float ticksAfterMove = vm.getAnimationTicks();
      assertTrue(ticksAfterMove > 0f);

      float pausedDt = RenderState.computeVisualUpdateDt(10.2f, 10.1f, world.getSecondsPerTick(), true);
      assertEquals(0f, pausedDt, 1e-6f);
      vm.update(pausedDt);
      assertEquals(ticksAfterMove, vm.getAnimationTicks(), 1e-6f);

      World pausedWorld = createWorld(GameSpeed.PAUSE);
      float gamePausedDt = RenderState.computeVisualUpdateDt(10.3f, 10.2f, pausedWorld.getSecondsPerTick(), false);
      assertEquals(0f, gamePausedDt, 1e-6f);
      vm.update(gamePausedDt);
      assertEquals(ticksAfterMove, vm.getAnimationTicks(), 1e-6f);
    }
  }
}
