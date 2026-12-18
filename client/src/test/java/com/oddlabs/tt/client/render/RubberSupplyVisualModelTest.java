package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.NotificationListener;
import com.oddlabs.tt.simulation.landscape.SpawnLocation;
import com.oddlabs.tt.simulation.landscape.TreePlacement;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.AbstractElementNode;
import com.oddlabs.tt.simulation.model.ElementNode;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.RubberGroup;
import com.oddlabs.tt.simulation.model.RubberSupply;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Verifies clip advancement and state epoch resets in {@link RubberSupplyVisualModel}.
@NullMarked
final class RubberSupplyVisualModelTest {
  private static World createWorldWithTrees() {
    FlatLandscape base = FlatLandscape.create(64);
    Landscape landscape =
        new Landscape() {
          @Override
          public IslandConfig config() {
            return base.config();
          }

          @Override
          public float[] heightmap() {
            return base.heightmap();
          }

          @Override
          public List<TreePlacement> trees() {
            return List.of(new TreePlacement(20, 20), new TreePlacement(26, 26));
          }

          @Override
          public boolean[][] accessGrid() {
            return base.accessGrid();
          }

          @Override
          public byte[][] buildGrid() {
            return base.buildGrid();
          }

          @Override
          public List<List<SpawnLocation>> startingLocations() {
            return base.startingLocations();
          }
        };
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static @Nullable RubberSupply findFirstRubberSupply(AbstractElementNode<Model> node) {
    for (Model m = node.getModels().getFirst(); m != null; m = m.getNext()) {
      if (m instanceof RubberSupply rubber) {
        return rubber;
      }
    }
    if (node instanceof ElementNode<Model> elementNode) {
      for (AbstractElementNode<Model> child : elementNode.children()) {
        RubberSupply found = findFirstRubberSupply(child);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  @Test
  void advancesClipsAndResetsOnStateEpochChange() {
    World world = createWorldWithTrees();
    new RubberGroup(world);
    RubberSupply rubber = findFirstRubberSupply(world.getElementRoot());
    assertNotNull(rubber);
    SpriteKey spriteKey = new SpriteKey(1, new BoundingBox[0]);

    try (RubberSupplyVisualModel vm = new RubberSupplyVisualModel(rubber, spriteKey)) {
      assertEquals(RubberSupply.State.IDLING.ordinal(), vm.getAnimation());
      vm.update(1.0f);
      assertEquals(0.5f, vm.getAnimationTicks(), 1e-6f);

      rubber.hit();
      assertEquals(RubberSupply.State.DYING.ordinal(), vm.getAnimation());
      assertEquals(0f, vm.getAnimationTicks(), 1e-6f);

      vm.update(3.0f);
      assertEquals(1.0f, vm.getAnimationTicks(), 1e-6f);
    }
  }

  @Test
  void rubberRemoveNotifiesListenerAndDetachesFromVisualModelRegistry() {
    World world = createWorldWithTrees();
    new RubberGroup(world);
    RubberSupply rubber = findFirstRubberSupply(world.getElementRoot());
    assertNotNull(rubber);
    SpriteKey spriteKey = new SpriteKey(1, new BoundingBox[0]);
    VisualModelRegistry registry =
        new VisualModelRegistry(m -> new RubberSupplyVisualModel((RubberSupply) m, spriteKey));
    AtomicReference<Model> removedModel = new AtomicReference<>();
    world.setNotificationListener(
        new NotificationListener() {
          @Override
          public void onModelRemoved(Model model) {
            removedModel.set(model);
            registry.detachOrClose(model);
          }
        });

    registry.getOrCreate(rubber);
    assertEquals(1, registry.activeModels().size());

    rubber.remove();
    assertSame(rubber, removedModel.get());
    assertTrue(registry.activeModels().isEmpty());
    registry.close();
  }

  @Test
  void advancesThroughPeckingRunningAndFlyingStates() {
    World world = createWorldWithTrees();
    new RubberGroup(world);
    RubberSupply rubber = findFirstRubberSupply(world.getElementRoot());
    assertNotNull(rubber);
    SpriteKey spriteKey = new SpriteKey(1, new BoundingBox[0]);
    EnumSet<RubberSupply.State> observed = EnumSet.noneOf(RubberSupply.State.class);

    try (RubberSupplyVisualModel vm = new RubberSupplyVisualModel(rubber, spriteKey)) {
      int previousEpoch = rubber.getStateEpoch();
      EnumSet<RubberSupply.State> required =
          EnumSet.of(RubberSupply.State.PECKING, RubberSupply.State.RUNNING, RubberSupply.State.FLYING);
      for (int i = 0; i < 100_000 && !observed.containsAll(required); i++) {
        rubber.animate(AnimationManager.ANIMATION_SECONDS_PER_TICK);
        RubberSupply.State state = rubber.getState();
        int epoch = rubber.getStateEpoch();
        if (epoch != previousEpoch && !observed.contains(state)) {
          observed.add(state);
          assertEquals(state.ordinal(), vm.getAnimation());
          assertEquals(0f, vm.getAnimationTicks(), 1e-6f);
          vm.update(1.0f);
          switch (state) {
            case PECKING -> assertEquals(50f / 120f, vm.getAnimationTicks(), 1e-6f);
            case RUNNING, FLYING -> assertEquals(8f, vm.getAnimationTicks(), 1e-6f);
            case IDLING, DYING -> {}
          }
        }
        previousEpoch = epoch;
      }
      assertTrue(observed.contains(RubberSupply.State.PECKING), "Expected PECKING state, saw: " + observed);
      assertTrue(observed.contains(RubberSupply.State.RUNNING), "Expected RUNNING state, saw: " + observed);
      assertTrue(observed.contains(RubberSupply.State.FLYING), "Expected FLYING state, saw: " + observed);
    }
  }
}
