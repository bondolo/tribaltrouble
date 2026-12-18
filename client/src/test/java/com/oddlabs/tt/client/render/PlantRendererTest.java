package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.DebugFlags;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.PlantLocation;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies angle determinism, fade calculation, distance/frustum culling, and debug toggling in {@link PlantRenderer}.
@NullMarked
final class PlantRendererTest {
  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(256);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static CameraState createDownwardOrthoCamera(float centerX, float centerY, float halfExtent) {
    CameraState camera = new CameraState();
    camera.setCamera(centerX, centerY, 50f, CameraState.MIN_ANGLE, 0f);
    Matrix4f proj = new Matrix4f().ortho(-halfExtent, halfExtent, -halfExtent, halfExtent, 1f, 100f);
    camera.setView(proj, 100, 100);
    return camera;
  }

  @SuppressWarnings("unchecked")
  private static List<PlantLocation>[] emptyPlantArray() {
    List<PlantLocation>[] arr = new List[Landscape.NUM_PLANT_TYPES];
    for (int i = 0; i < arr.length; i++) {
      arr[i] = List.of();
    }
    return arr;
  }

  @Test
  void computesDeterministicAnglesAndSmoothFadeAlpha() {
    float twoPi = (float) (2.0 * Math.PI);
    float angleA1 = PlantRenderer.computePlantAngle(0, 10f, 20f);
    float angleA2 = PlantRenderer.computePlantAngle(0, 10f, 20f);
    float angleB = PlantRenderer.computePlantAngle(1, 10f, 20f);
    float angleC = PlantRenderer.computePlantAngle(0, 11f, 20f);

    assertEquals(angleA1, angleA2, 1e-6f);
    assertTrue(angleA1 >= 0f && angleA1 < twoPi);
    assertNotEquals(angleA1, angleB);
    assertNotEquals(angleA1, angleC);

    assertEquals(Color.Linear.WHITE, PlantRenderer.computeFadeColor(0f));
    float startSq = PlantRenderer.START_FADE_DIST * PlantRenderer.START_FADE_DIST;
    assertEquals(Color.Linear.WHITE, PlantRenderer.computeFadeColor(startSq));

    float midDist = 0.5f * (PlantRenderer.START_FADE_DIST + PlantRenderer.PLANTS_CUT_DIST);
    Color.Linear midColor = PlantRenderer.computeFadeColor(midDist * midDist);
    assertEquals(0.5f, midColor.a(), 0.01f);

    float cutSq = PlantRenderer.PLANTS_CUT_DIST * PlantRenderer.PLANTS_CUT_DIST;
    Color.Linear cutColor = PlantRenderer.computeFadeColor(cutSq);
    assertEquals(0f, cutColor.a(), 1e-6f);
  }

  @Test
  void collectsWithinDistanceAndFrustumAndRespectsDebugFlag() {
    World world = createWorld();
    List<PlantLocation>[] plants = emptyPlantArray();
    plants[0] = List.of(new PlantLocation(20f, 20f));
    plants[2] = List.of(new PlantLocation(460f, 20f));

    BoundingBox[] localBounds = {new BoundingBox(-0.5f, 0.5f, -0.5f, 0.5f, 0f, 1f)};
    PlantRenderer renderer = new PlantRenderer(world.getHeightMap(), plants, localBounds);

    record Emitted(int type, float x, float y, float z, float alpha) {}
    List<Emitted> collected = new ArrayList<>();

    boolean previousDrawPlants = DebugFlags.draw_plants;
    try {
      DebugFlags.draw_plants = true;
      CameraState nearCamera = createDownwardOrthoCamera(20f, 20f, 5f);
      renderer.collectVisible(
          nearCamera,
          1.0f,
          (type, transform, color, _) ->
              collected.add(new Emitted(type, transform.m30(), transform.m31(), transform.m32(), color.a())));

      assertEquals(1, collected.size());
      assertEquals(0, collected.getFirst().type());
      assertEquals(20f, collected.getFirst().x(), 1e-5f);
      assertEquals(20f, collected.getFirst().y(), 1e-5f);
      assertEquals(5f, collected.getFirst().z(), 1e-5f);
      assertEquals(1f, collected.getFirst().alpha(), 1e-5f);

      collected.clear();
      CameraState awayCamera = createDownwardOrthoCamera(80f, 80f, 5f);
      renderer.collectVisible(
          awayCamera, 1.0f, (type, _, color, _) -> collected.add(new Emitted(type, 0f, 0f, 0f, color.a())));
      assertTrue(collected.isEmpty());

      awayCamera.setNoDetailMode(true);
      renderer.collectVisible(
          awayCamera, 1.0f, (type, _, color, _) -> collected.add(new Emitted(type, 0f, 0f, 0f, color.a())));
      assertEquals(1, collected.size());
      assertEquals(0, collected.getFirst().type());

      collected.clear();
      DebugFlags.draw_plants = false;
      renderer.collectVisible(
          nearCamera, 1.0f, (type, _, color, _) -> collected.add(new Emitted(type, 0f, 0f, 0f, color.a())));
      assertTrue(collected.isEmpty());
    } finally {
      DebugFlags.draw_plants = previousDrawPlants;
    }
  }
}
