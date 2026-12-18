package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.Accessory;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import java.util.SequencedCollection;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Verifies {@link VisualModelRegistry} caching, detachment, update expiration, and close behavior.
@NullMarked
final class VisualModelRegistryTest {

  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(32);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static final class DummyModel extends Model {
    DummyModel(World world) {
      super(world);
    }

    @Override
    protected BoundingBox @Nullable [] getLocalBounds() {
      return null;
    }
  }

  private static final class FakeVisualModel implements VisualModel {
    private final Model model;
    private boolean expired;
    private boolean closed;
    private float accumulatedDt;

    FakeVisualModel(Model model, boolean initiallyExpired) {
      this.model = model;
      this.expired = initiallyExpired;
    }

    @Override
    public Model getModel() {
      return model;
    }

    @Override
    public SequencedCollection<Accessory> getAccessories() {
      return List.of();
    }

    @Override
    public boolean isExpired() {
      return expired;
    }

    void setExpired(boolean expired) {
      this.expired = expired;
    }

    @Override
    public void update(float dt) {
      accumulatedDt += dt;
    }

    float getAccumulatedDt() {
      return accumulatedDt;
    }

    boolean isClosed() {
      return closed;
    }

    @Override
    public void close() {
      closed = true;
    }

    @Override
    public void addAccessory(Accessory accessory) {}

    @Override
    public void visit(RenderState renderState) {}
  }

  @Test
  void getOrCreateCachesPerModelInstance() {
    World world = createWorld();
    DummyModel modelA = new DummyModel(world);
    DummyModel modelB = new DummyModel(world);
    AtomicInteger creations = new AtomicInteger();
    VisualModelRegistry registry =
        new VisualModelRegistry(model -> {
          creations.incrementAndGet();
          return new FakeVisualModel(model, true);
        });

    VisualModel vmA1 = registry.getOrCreate(modelA);
    VisualModel vmA2 = registry.getOrCreate(modelA);
    VisualModel vmB = registry.getOrCreate(modelB);

    assertSame(vmA1, vmA2);
    assertNotSame(vmA1, vmB);
    assertEquals(2, creations.get());
    assertEquals(2, registry.activeModels().size());
  }

  @Test
  void detachOrCloseImmediatelyClosesExpiredModelAndIgnoresUntracked() {
    World world = createWorld();
    DummyModel tracked = new DummyModel(world);
    DummyModel untracked = new DummyModel(world);
    VisualModelRegistry registry = new VisualModelRegistry(model -> new FakeVisualModel(model, true));

    FakeVisualModel vm = (FakeVisualModel) registry.getOrCreate(tracked);
    registry.detachOrClose(untracked);
    assertFalse(vm.isClosed());
    assertEquals(1, registry.activeModels().size());

    registry.detachOrClose(tracked);
    assertTrue(vm.isClosed());
    assertTrue(registry.activeModels().isEmpty());
    assertTrue(registry.detachedModels().isEmpty());
  }

  @Test
  void detachOrCloseRetainsNonExpiredUntilUpdateExpiresIt() {
    World world = createWorld();
    DummyModel activeModel = new DummyModel(world);
    DummyModel detachingModel = new DummyModel(world);
    VisualModelRegistry registry = new VisualModelRegistry(model -> new FakeVisualModel(model, false));

    FakeVisualModel activeVm = (FakeVisualModel) registry.getOrCreate(activeModel);
    FakeVisualModel detachingVm = (FakeVisualModel) registry.getOrCreate(detachingModel);

    registry.detachOrClose(detachingModel);
    assertFalse(detachingVm.isClosed());
    assertEquals(1, registry.activeModels().size());
    assertEquals(1, registry.detachedModels().size());

    registry.update(0.25f);
    assertEquals(0.25f, activeVm.getAccumulatedDt(), 1e-6f);
    assertEquals(0.25f, detachingVm.getAccumulatedDt(), 1e-6f);
    assertFalse(detachingVm.isClosed());
    assertEquals(1, registry.detachedModels().size());

    detachingVm.setExpired(true);
    registry.update(0.5f);
    assertEquals(0.75f, activeVm.getAccumulatedDt(), 1e-6f);
    assertEquals(0.75f, detachingVm.getAccumulatedDt(), 1e-6f);
    assertTrue(detachingVm.isClosed());
    assertTrue(registry.detachedModels().isEmpty());
    assertEquals(1, registry.activeModels().size());
  }

  @Test
  void closeClosesAllActiveAndDetachedModels() {
    World world = createWorld();
    DummyModel activeModel = new DummyModel(world);
    DummyModel detachedModel = new DummyModel(world);
    VisualModelRegistry registry = new VisualModelRegistry(model -> new FakeVisualModel(model, false));

    FakeVisualModel activeVm = (FakeVisualModel) registry.getOrCreate(activeModel);
    FakeVisualModel detachedVm = (FakeVisualModel) registry.getOrCreate(detachedModel);
    registry.detachOrClose(detachedModel);

    registry.close();
    assertTrue(activeVm.isClosed());
    assertTrue(detachedVm.isClosed());
    assertTrue(registry.activeModels().isEmpty());
    assertTrue(registry.detachedModels().isEmpty());
  }
}
