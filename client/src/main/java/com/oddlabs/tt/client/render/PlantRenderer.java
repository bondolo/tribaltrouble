package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.client.resource.AssetRegistry;
import com.oddlabs.tt.engine.render.BoundingMode;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.DebugFlags;
import com.oddlabs.tt.engine.render.RenderQueues;
import com.oddlabs.tt.engine.render.RenderTools;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.SpriteRenderer;
import com.oddlabs.tt.engine.render.WaveAnimation;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.landscape.PlantLocation;
import com.oddlabs.util.Color;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/// Manages client-side ground plant placements, frustum/distance culling, wind sway, and fade submission.
final class PlantRenderer {
  static final float START_FADE_DIST = 120f;
  static final float PLANTS_CUT_DIST = 350f;
  private static final float PLANT_WAVE_SCALE = 0.010f;
  private static final int PLANT_FADE_STEPS = 256;
  private static final Color.Linear[] PLANT_FADE_COLORS = new Color.Linear[PLANT_FADE_STEPS];

  static {
    for (int i = 0; i < PLANT_FADE_STEPS; i++) {
      PLANT_FADE_COLORS[i] = new Color.Linear(1f, 1f, 1f, i / 255.0f);
    }
  }

  private record PlantInstance(float x, float y, float z, float angle, FixedBounds worldBounds) {}

  @FunctionalInterface
  interface PlantSink {
    void accept(int type, Matrix4fc transform, Color.Linear color, FixedBounds worldBounds);
  }

  private final PlantInstance[][] plantsByType;
  private final SpriteRenderer @Nullable [] renderersByType;
  private final WaveAnimation plantWaveAnimation = new WaveAnimation(PLANT_WAVE_SCALE);
  private final Matrix4f tempMatrix = new Matrix4f();

  PlantRenderer(
      HeightMap heightMap,
      Terrain terrain,
      List<PlantLocation>[] plantLocations,
      AssetRegistry assets,
      RenderQueues renderQueues) {
    int typeCount = plantLocations.length;
    this.renderersByType = new SpriteRenderer[typeCount];
    List<FixedBounds> localBoundsByType = new ArrayList<>(typeCount);
    for (int t = 0; t < typeCount; t++) {
      SpriteKey sprite = assets.getPlantSprite(terrain, t);
      renderersByType[t] = renderQueues.getRenderer(sprite);
      List<FixedBounds> bounds = sprite.bounds();
      localBoundsByType.add(bounds.isEmpty() ? FixedBounds.EMPTY : bounds.getFirst());
    }
    this.plantsByType = buildInstances(heightMap, plantLocations, localBoundsByType);
  }

  PlantRenderer(HeightMap heightMap, List<PlantLocation>[] plantLocations, List<FixedBounds> localBoundsByType) {
    this.renderersByType = null;
    this.plantsByType = buildInstances(heightMap, plantLocations, localBoundsByType);
  }

  private static PlantInstance[][] buildInstances(
      HeightMap heightMap, List<PlantLocation>[] plantLocations, List<FixedBounds> localBoundsByType) {
    PlantInstance[][] byType = new PlantInstance[plantLocations.length][];
    Matrix4f boxMatrix = new Matrix4f();
    BoundingBox scratch = new BoundingBox();
    for (int t = 0; t < plantLocations.length; t++) {
      List<PlantLocation> placements = plantLocations[t];
      PlantInstance[] instances = new PlantInstance[placements.size()];
      FixedBounds localBounds = localBoundsByType.get(t % localBoundsByType.size());
      for (int i = 0; i < placements.size(); i++) {
        PlantLocation loc = placements.get(i);
        float x = loc.x();
        float y = loc.y();
        float z = heightMap.getNearestHeight(x, y);
        float angle = computePlantAngle(t, x, y);
        boxMatrix.translation(x, y, z).rotateZ(angle);
        scratch.setTransformedBounds(localBounds, boxMatrix);
        instances[i] = new PlantInstance(x, y, z, angle, scratch.toFixedBounds());
      }
      byType[t] = instances;
    }
    return byType;
  }

  static float computePlantAngle(int type, float x, float y) {
    long mixed = VisualHash.mix64(VisualHash.saltType(VisualHash.packFloats(x, y), type));
    return VisualHash.unitFloat(mixed) * (float) (2.0 * Math.PI);
  }

  static Color.Linear computeFadeColor(float distSquared) {
    if (distSquared <= START_FADE_DIST * START_FADE_DIST) {
      return Color.Linear.WHITE;
    }
    float cameraDist = (float) Math.sqrt(distSquared);
    float t = Math.clamp((cameraDist - START_FADE_DIST) / (PLANTS_CUT_DIST - START_FADE_DIST), 0f, 1f);
    float alpha = 1f - (t * t * (3f - 2f * t));
    int index = Math.clamp(Math.round(alpha * 255f), 0, 255);
    return PLANT_FADE_COLORS[index];
  }

  void collectVisible(CameraState camera, float currentTime, PlantSink sink) {
    if (!DebugFlags.draw_plants) {
      return;
    }
    if (currentTime >= 0f) {
      plantWaveAnimation.setTime(currentTime);
    }
    float camX = camera.getCurrentX();
    float camY = camera.getCurrentY();
    float camZ = camera.getCurrentZ();
    float maxDistSq = PLANTS_CUT_DIST * PLANTS_CUT_DIST;
    boolean noDetail = camera.inNoDetailMode();
    var frustum = camera.getFrustum();

    for (int t = 0; t < plantsByType.length; t++) {
      for (PlantInstance plant : plantsByType[t]) {
        float distSq = RenderTools.getEyeDistanceSquared(plant.worldBounds(), camX, camY, camZ);
        if (distSq > maxDistSq) {
          continue;
        }
        if (!noDetail && !plant.worldBounds().testFrustum(frustum)) {
          continue;
        }
        tempMatrix.translation(plant.x(), plant.y(), plant.z()).rotateZ(plant.angle());
        plantWaveAnimation.mulRotation(tempMatrix);
        sink.accept(t, tempMatrix, computeFadeColor(distSq), plant.worldBounds());
      }
    }
  }

  void render(CameraState camera, float currentTime) {
    if (renderersByType == null) {
      return;
    }
    boolean drawBounds = DebugFlags.isBoundsEnabled(BoundingMode.PLAYERS);
    collectVisible(
        camera,
        currentTime,
        (type, transform, color, worldBounds) -> {
          if (drawBounds) {
            RenderTools.draw(worldBounds, RenderTools.BOUNDS_COLOR_SCENERY);
          }
          renderersByType[type].addOpaqueInstance(transform, color, Color.Linear.TRANSPARENT);
        });
  }
}
