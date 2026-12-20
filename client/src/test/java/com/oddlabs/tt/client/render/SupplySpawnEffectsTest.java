package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.audio.AudioImplementation;
import com.oddlabs.tt.audio.AudioParameters;
import com.oddlabs.tt.audio.AudioPlayer;
import com.oddlabs.tt.audio.AudioSource;
import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.effects.particle.Emitter;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.TextureKey;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.RockSupply;
import com.oddlabs.tt.simulation.model.RubberGroup;
import com.oddlabs.tt.simulation.model.RubberSupply;
import com.oddlabs.tt.simulation.model.SupplyModel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Verifies that spawning supply crack decals and emitters are submitted and pruned independently of quadtree culling.
@NullMarked
final class SupplySpawnEffectsTest {
  private static final int GRID_SIZE = 64;
  private static final float CAMERA_Z = 50f;
  private static final float HALF_EXTENT = 10f;

  private record SubmittedDecal(SupplyModel model, SupplyVisualModel.DecalProperties decal) {}

  private static final class NoOpAudioPlayer implements AudioPlayer {
    private final AudioParameters params;

    NoOpAudioPlayer(AudioParameters params) {
      this.params = params;
    }

    @Override
    public AudioParameters getParameters() {
      return params;
    }

    @Override
    public @Nullable AudioSource getSource() {
      return null;
    }

    @Override
    public boolean isPlaying() {
      return false;
    }

    @Override
    public void setGain(float gain) {}

    @Override
    public void setPosition(float x, float y, float z) {}

    @Override
    public AudioPlayer stop() {
      return this;
    }

    @Override
    public AudioPlayer stop(float decayRate) {
      return this;
    }
  }

  private static AudioImplementation noOpAudio() {
    return (_, _, _, params) -> new NoOpAudioPlayer(params);
  }

  private static CameraState createDownwardOrthoCamera(float centerX, float centerY) {
    CameraState camera = new CameraState();
    camera.setCamera(centerX, centerY, CAMERA_Z, CameraState.MIN_ANGLE, 0f);
    Matrix4f proj = new Matrix4f().ortho(-HALF_EXTENT, HALF_EXTENT, -HALF_EXTENT, HALF_EXTENT, 1f, 100f);
    camera.setView(proj, 100, 100);
    return camera;
  }

  private static SpriteKey dummySprite() {
    return new SpriteKey(1, new BoundingBox[0]);
  }

  private static TextureKey[] dummySmokeTextures() {
    return new TextureKey[] {new TextureKey(0)};
  }

  @Test
  void submitsCrackDecalWhenDecalOverlapsFrustumEvenIfBoulderIsOutside() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    RockSupply rock = new RockSupply(world, 32, 32, 32f, 32f, false);
    try (RockSupplyVisualModel rockVm =
        new RockSupplyVisualModel(rock, noOpAudio(), dummySprite(), SupplySpawnEffectsTest::dummySmokeTextures)) {
      rockVm.setSpawnProgress(0.5f);
      SupplyVisualModel.DecalProperties decal = rockVm.getDecalProperties();
      float decalRadius = decal.diameter() * 0.5f;
      assertTrue(decal.opacity() > 0f);

      CameraState overlappingCamera =
          createDownwardOrthoCamera(rock.getPositionX() + decalRadius - 0.1f + HALF_EXTENT, rock.getPositionY());
      Set<SupplyVisualModel> spawning = new LinkedHashSet<>();
      spawning.add(rockVm);
      List<SubmittedDecal> decals = new ArrayList<>();
      List<Emitter<?>> emitters = new ArrayList<>();

      RenderState.collectSpawningSupplyEffects(
          spawning,
          overlappingCamera,
          _ -> {},
          (model, props) -> decals.add(new SubmittedDecal(model, props)),
          emitters);

      assertEquals(1, decals.size());
      assertEquals(rock, decals.getFirst().model());
      assertEquals(decal, decals.getFirst().decal());

      CameraState farCamera =
          createDownwardOrthoCamera(rock.getPositionX() + decalRadius + 0.5f + HALF_EXTENT, rock.getPositionY());
      decals.clear();
      RenderState.collectSpawningSupplyEffects(
          spawning, farCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertTrue(decals.isEmpty());
    }

    float wideDiameter = (rock.bmax_x - rock.getPositionX()) * 2.0f + 4.0f;
    SupplyVisualModel.DecalProperties wideDecal =
        new SupplyVisualModel.DecalProperties(null, 1.0f, wideDiameter, 10.0f);
    try (AbstractSupplyVisualModel<RockSupply> wideDecalVm =
        new AbstractSupplyVisualModel<>(rock, dummySprite()) {
          @Override
          public DecalProperties getDecalProperties() {
            return wideDecal;
          }
        }) {
      wideDecalVm.setSpawnProgress(0.5f);
      CameraState edgeCamera = createDownwardOrthoCamera(rock.bmax_x + 0.5f + HALF_EXTENT, rock.getPositionY());
      assertFalse(rock.testFrustum(edgeCamera.getFrustum()));

      Set<SupplyVisualModel> spawning = new LinkedHashSet<>();
      spawning.add(wideDecalVm);
      List<SubmittedDecal> decals = new ArrayList<>();
      List<Emitter<?>> emitters = new ArrayList<>();

      RenderState.collectSpawningSupplyEffects(
          spawning, edgeCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertEquals(1, decals.size());
      assertEquals(rock, decals.getFirst().model());
      assertEquals(wideDecal, decals.getFirst().decal());

      CameraState pastDecalCamera = createDownwardOrthoCamera(rock.bmax_x + 2.5f + HALF_EXTENT, rock.getPositionY());
      decals.clear();
      RenderState.collectSpawningSupplyEffects(
          spawning, pastDecalCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertTrue(decals.isEmpty());
    }
  }

  @Test
  void submitsSpawnEmittersAndPrunesWhenSpawnCompletesOrSupplyDies() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    RockSupply rock = new RockSupply(world, 20, 20, 20f, 20f, false);
    IronSupply iron = new IronSupply(world, 40, 40, 40f, 40f, false);
    try (RockSupplyVisualModel rockVm =
            new RockSupplyVisualModel(rock, noOpAudio(), dummySprite(), SupplySpawnEffectsTest::dummySmokeTextures);
        IronSupplyVisualModel ironVm =
            new IronSupplyVisualModel(
                iron, noOpAudio(), dummySprite(), dummySprite(), SupplySpawnEffectsTest::dummySmokeTextures)) {
      CameraState farCamera = createDownwardOrthoCamera(200f, 200f);
      Set<SupplyVisualModel> spawning = new LinkedHashSet<>();
      spawning.add(rockVm);
      spawning.add(ironVm);

      rockVm.setSpawnProgress(0.2f);
      rockVm.update(0.05f);
      ironVm.setSpawnProgress(0.05f);
      ironVm.update(0.05f);

      List<SubmittedDecal> decals = new ArrayList<>();
      List<Emitter<?>> emitters = new ArrayList<>();
      RenderState.collectSpawningSupplyEffects(
          spawning, farCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertEquals(2, emitters.size());
      assertTrue(decals.isEmpty());

      ironVm.setSpawnProgress(0.2f);
      ironVm.update(0.05f);
      emitters.clear();
      RenderState.collectSpawningSupplyEffects(
          spawning, farCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      // Rock smoke + iron trail (one-shot), flash, puff, debris, and cooling smoke.
      assertTrue(emitters.size() >= 2);
      assertTrue(decals.isEmpty());

      rockVm.completeSpawn();
      while (!iron.isEmpty()) {
        iron.hit();
      }
      emitters.clear();
      RenderState.collectSpawningSupplyEffects(
          spawning, farCamera, _ -> {}, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertTrue(spawning.isEmpty());
      assertTrue(emitters.isEmpty());
      assertTrue(decals.isEmpty());
    }
  }

  @Test
  void isCrackDecalVisibleHandlesEmptyDecalsAndNoDetailMode() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    RockSupply rock = new RockSupply(world, 32, 32, 32f, 32f, false);
    CameraState farCamera = createDownwardOrthoCamera(200f, 200f);
    SupplyVisualModel.DecalProperties visibleDecal = new SupplyVisualModel.DecalProperties(null, 1.0f, 4.0f, 10.0f);

    assertFalse(RenderState.isCrackDecalVisible(farCamera, rock, SupplyVisualModel.DecalProperties.NONE));
    assertFalse(RenderState.isCrackDecalVisible(farCamera, rock, visibleDecal));
    assertTrue(RenderState.isCrackDecalVisible(null, rock, visibleDecal));

    farCamera.setNoDetailMode(true);
    assertTrue(RenderState.isCrackDecalVisible(farCamera, rock, visibleDecal));
  }

  @Test
  void submitsFallingIronMeteorMeshWhenOnlySkyPositionIsInFrustum() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    IronSupply iron = new IronSupply(world, 32, 32, 32f, 32f, false);
    RubberSupply rubber = new RubberSupply(world, 33, 32, 33f, 32f, new RubberGroup(world), 34f, 33f);
    try (IronSupplyVisualModel ironVm =
            new IronSupplyVisualModel(
                iron, noOpAudio(), dummySprite(), dummySprite(), SupplySpawnEffectsTest::dummySmokeTextures);
        RubberSupplyVisualModel rubberVm = new RubberSupplyVisualModel(rubber, dummySprite())) {
      ironVm.setSpawnProgress(0.03f);
      rubberVm.setSpawnProgress(0.5f);
      float offsetZ = ironVm.getOffsetZ();
      assertTrue(offsetZ > 100f);

      float meteorZ = iron.getPositionZ() + offsetZ;
      CameraState skyCamera = new CameraState();
      skyCamera.setCamera(iron.getPositionX(), iron.getPositionY(), meteorZ + 50f, CameraState.MIN_ANGLE, 0f);
      Matrix4f proj = new Matrix4f().ortho(-HALF_EXTENT, HALF_EXTENT, -HALF_EXTENT, HALF_EXTENT, 30f, 70f);
      skyCamera.setView(proj, 100, 100);

      assertFalse(iron.testFrustum(skyCamera.getFrustum()));

      Set<SupplyVisualModel> spawning = new LinkedHashSet<>();
      spawning.add(ironVm);
      spawning.add(rubberVm);
      List<SupplyModel> meshes = new ArrayList<>();
      List<SubmittedDecal> decals = new ArrayList<>();
      List<Emitter<?>> emitters = new ArrayList<>();

      RenderState.collectSpawningSupplyEffects(
          spawning, skyCamera, meshes::add, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertEquals(List.of(iron), meshes);

      skyCamera.setNoDetailMode(true);
      meshes.clear();
      RenderState.collectSpawningSupplyEffects(
          spawning, skyCamera, meshes::add, (model, props) -> decals.add(new SubmittedDecal(model, props)), emitters);

      assertEquals(List.of(iron), meshes);
    }
  }

  @Test
  void supplySpawnAnimationStopsEarlyWhenSupplyDies() {
    World world = TestWorlds.flatSinglePlayer(GRID_SIZE);
    RockSupply rock = new RockSupply(world, 32, 32, 32f, 32f, false);
    try (RockSupplyVisualModel rockVm =
        new RockSupplyVisualModel(rock, noOpAudio(), dummySprite(), SupplySpawnEffectsTest::dummySmokeTextures)) {
      new SupplySpawnAnimation(rockVm);
      assertTrue(rockVm.isSpawning());

      while (!rock.isEmpty()) {
        rock.hit();
      }
      world.getAnimationManagerGameTime().runAnimations(0.05f);

      assertFalse(rockVm.isSpawning());
      assertEquals(1.0f, rockVm.getSpawnProgress());
    }
  }
}
