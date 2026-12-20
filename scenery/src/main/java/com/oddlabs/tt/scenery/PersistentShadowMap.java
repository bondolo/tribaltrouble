package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.engine.render.Texture;
import com.oddlabs.tt.engine.render.state.SceneLighting;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup;
import com.oddlabs.tt.simulation.landscape.PlantLocation;
import com.oddlabs.tt.simulation.landscape.TreeGroup;
import com.oddlabs.tt.simulation.landscape.TreeLeaf;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.AbstractElementNode;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.ElementNode;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.RockSupply;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/// Caches static and semi-persistent island terrain shadows into a two-channel texture. Channel R stores dynamic
/// swaying tree canopy shadows, and Channel G stores stationary structure, rock, and plant shadows.
final class PersistentShadowMap implements AutoCloseable {
  static final int RESOLUTION = 1024;
  private static final int CHANNELS = 2;
  static final int CHAN_SWAY = 0; // Channel R: dynamic swaying tree canopies
  static final int CHAN_STATIC = 1; // Channel G: stationary structures, buildings, rocks, plants
  private static final float SHADOW_STAMP_MARGIN = 1.0f;
  private static final float SHADOW_EXPAND_MARGIN = 2.0f;
  private static final float NEIGHBOR_SEARCH_MARGIN = 25.0f;
  private static final float SHADOW_OFFSET_FACTOR = 0.5625f;
  private static final float MIN_SHADOW_THRESHOLD = 0.001f;
  private static final float CANOPY_FALLOFF_WEIGHT = 0.75f;
  private static final float CONTACT_SHADOW_DECAY = 12.0f;
  private static final float CONTACT_SHADOW_WEIGHT = 0.40f;
  private static final float PLANT_SHADOW_DIAMETER = 1.0f;
  private static final float PLANT_SHADOW_OPACITY = 0.35f;
  private static final float LIGHT_DIR_X = SceneLighting.CANONICAL.lightDirection().x();
  private static final float LIGHT_DIR_Y = SceneLighting.CANONICAL.lightDirection().y();

  @FunctionalInterface
  interface RegionUploader {
    void upload(int x, int y, int width, int height, float[] subPixels);
  }

  private final float[] pixels = new float[RESOLUTION * RESOLUTION * CHANNELS];
  private final @Nullable Texture texture;
  private final RegionUploader regionUploader;
  private final World world;
  private final PlantLocation[] plants;
  private final float metersToTexels;
  private final float texelsToMeters;

  PersistentShadowMap(World world, List<PlantLocation>[] plants) {
    this.world = world;
    this.plants = Arrays.stream(plants).flatMap(List::stream).toArray(PlantLocation[]::new);
    float metersPerWorld = (float) world.getHeightMap().getMetersPerWorld();
    this.metersToTexels = RESOLUTION / metersPerWorld;
    this.texelsToMeters = metersPerWorld / RESOLUTION;

    bakeInitialMap();
    this.texture =
        new Texture(pixels, RESOLUTION, RESOLUTION, GL30.GL_RG8, GL11.GL_LINEAR, GL11.GL_LINEAR, GL12.GL_CLAMP_TO_EDGE);
    this.regionUploader = this.texture::update;
  }

  PersistentShadowMap(World world, List<PlantLocation>[] plants, RegionUploader regionUploader) {
    this.world = world;
    this.plants = Arrays.stream(plants).flatMap(List::stream).toArray(PlantLocation[]::new);
    float metersPerWorld = (float) world.getHeightMap().getMetersPerWorld();
    this.metersToTexels = RESOLUTION / metersPerWorld;
    this.texelsToMeters = metersPerWorld / RESOLUTION;

    bakeInitialMap();
    this.texture = null;
    this.regionUploader = regionUploader;
  }

  Texture getTexture() {
    if (texture == null) {
      throw new IllegalStateException("GPU texture unavailable in headless mode");
    }
    return texture;
  }

  float getPixel(int px, int py, int channel) {
    return pixels[(py * RESOLUTION + px) * CHANNELS + channel];
  }

  int worldToTexel(float meters) {
    return Math.clamp((int) Math.floor(meters * metersToTexels), 0, RESOLUTION - 1);
  }

  private record PixelBounds(int minPx, int maxPx, int minPy, int maxPy) {
    int width() {
      return maxPx - minPx + 1;
    }

    int height() {
      return maxPy - minPy + 1;
    }

    @Nullable PixelBounds intersect(int clipMinPx, int clipMaxPx, int clipMinPy, int clipMaxPy) {
      int clippedMinPx = Math.max(minPx, clipMinPx);
      int clippedMaxPx = Math.min(maxPx, clipMaxPx);
      int clippedMinPy = Math.max(minPy, clipMinPy);
      int clippedMaxPy = Math.min(maxPy, clipMaxPy);
      if (clippedMinPx > clippedMaxPx || clippedMinPy > clippedMaxPy) {
        return null;
      }
      return new PixelBounds(clippedMinPx, clippedMaxPx, clippedMinPy, clippedMaxPy);
    }
  }

  private record ShadowFootprint(float centerX, float centerY, float radius, PixelBounds bounds) {}

  private void bakeInitialMap() {
    forEachTree(
        world.getTreeRoot(),
        tree -> {
          if (!tree.isEmpty()) {
            stampTree(tree);
          }
        });
    forEachElement(world.getElementRoot(), this::stampStaticModel);
    for (PlantLocation plant : plants) {
      stampPlant(plant, 0, RESOLUTION - 1, 0, RESOLUTION - 1);
    }
  }

  void onTreeFelled(TreeSupply tree) {
    EntityVisualMetrics.TreeMetrics metrics = EntityVisualMetrics.tree(tree.getTreeType());
    PixelBounds bounds =
        computeFootprint(
                tree.getPositionX(),
                tree.getPositionY(),
                metrics.shadowDiameter(),
                metrics.shadowVerticalCenter(),
                SHADOW_EXPAND_MARGIN)
            .bounds();
    int minPx = bounds.minPx();
    int maxPx = bounds.maxPx();
    int minPy = bounds.minPy();
    int maxPy = bounds.maxPy();

    clearChannel(bounds, CHAN_SWAY);

    float searchMinX = minPx * texelsToMeters - NEIGHBOR_SEARCH_MARGIN;
    float searchMaxX = maxPx * texelsToMeters + NEIGHBOR_SEARCH_MARGIN;
    float searchMinY = minPy * texelsToMeters - NEIGHBOR_SEARCH_MARGIN;
    float searchMaxY = maxPy * texelsToMeters + NEIGHBOR_SEARCH_MARGIN;

    forEachOverlappingTree(
        world.getTreeRoot(),
        searchMinX,
        searchMaxX,
        searchMinY,
        searchMaxY,
        neighbor -> {
          if (neighbor != tree && !neighbor.isEmpty()) {
            stampTree(neighbor, minPx, maxPx, minPy, maxPy);
          }
        });

    uploadRegion(bounds);
  }

  void onTreeSpawned(TreeSupply tree) {
    PixelBounds bounds = stampTree(tree);
    if (bounds != null) {
      uploadRegion(bounds);
    }
  }

  private @Nullable PixelBounds stampTree(TreeSupply tree) {
    return stampTree(tree, 0, RESOLUTION - 1, 0, RESOLUTION - 1);
  }

  private @Nullable PixelBounds stampTree(TreeSupply tree, int clipMinPx, int clipMaxPx, int clipMinPy, int clipMaxPy) {
    EntityVisualMetrics.TreeMetrics metrics = EntityVisualMetrics.tree(tree.getTreeType());
    return stampShadow(
        tree.getPositionX(),
        tree.getPositionY(),
        metrics.shadowDiameter(),
        metrics.shadowOpacity(),
        metrics.shadowVerticalCenter(),
        CHAN_SWAY,
        clipMinPx,
        clipMaxPx,
        clipMinPy,
        clipMaxPy);
  }

  void onStaticModelAdded(Model model) {
    PixelBounds bounds = stampStaticModel(model);
    if (bounds != null) {
      uploadRegion(bounds);
    }
  }

  void onStaticModelRemoved(Model model) {
    if (!isStaticShadowCaster(model)) {
      return;
    }
    float diameter = EntityVisualMetrics.shadowDiameter(model);
    if (diameter <= MIN_SHADOW_THRESHOLD) {
      return;
    }
    PixelBounds bounds =
        computeFootprint(
                model.getPositionX(),
                model.getPositionY(),
                diameter,
                EntityVisualMetrics.shadowVerticalCenter(model),
                SHADOW_EXPAND_MARGIN)
            .bounds();
    int minPx = bounds.minPx();
    int maxPx = bounds.maxPx();
    int minPy = bounds.minPy();
    int maxPy = bounds.maxPy();

    clearChannel(bounds, CHAN_STATIC);

    float searchMinX = minPx * texelsToMeters - NEIGHBOR_SEARCH_MARGIN;
    float searchMaxX = maxPx * texelsToMeters + NEIGHBOR_SEARCH_MARGIN;
    float searchMinY = minPy * texelsToMeters - NEIGHBOR_SEARCH_MARGIN;
    float searchMaxY = maxPy * texelsToMeters + NEIGHBOR_SEARCH_MARGIN;

    forEachOverlappingElement(
        world.getElementRoot(),
        searchMinX,
        searchMaxX,
        searchMinY,
        searchMaxY,
        neighbor -> {
          if (neighbor != model) {
            stampStaticModel(neighbor, minPx, maxPx, minPy, maxPy);
          }
        });
    for (PlantLocation plant : plants) {
      float px = plant.x();
      float py = plant.y();
      if (px >= searchMinX && px <= searchMaxX && py >= searchMinY && py <= searchMaxY) {
        stampPlant(plant, minPx, maxPx, minPy, maxPy);
      }
    }

    uploadRegion(bounds);
  }

  private void stampPlant(PlantLocation plant, int clipMinPx, int clipMaxPx, int clipMinPy, int clipMaxPy) {
    stampShadow(
        plant.x(),
        plant.y(),
        PLANT_SHADOW_DIAMETER,
        PLANT_SHADOW_OPACITY,
        0.0f,
        CHAN_STATIC,
        clipMinPx,
        clipMaxPx,
        clipMinPy,
        clipMaxPy);
  }

  private @Nullable PixelBounds stampStaticModel(Model model) {
    return stampStaticModel(model, 0, RESOLUTION - 1, 0, RESOLUTION - 1);
  }

  private @Nullable PixelBounds stampStaticModel(
      Model model, int clipMinPx, int clipMaxPx, int clipMinPy, int clipMaxPy) {
    if (!isStaticShadowCaster(model)) {
      return null;
    }
    float diameter = EntityVisualMetrics.shadowDiameter(model);
    float opacity = EntityVisualMetrics.shadowOpacity(model);
    if (diameter <= MIN_SHADOW_THRESHOLD || opacity <= MIN_SHADOW_THRESHOLD) {
      return null;
    }
    return stampShadow(
        model.getPositionX(),
        model.getPositionY(),
        diameter,
        opacity,
        EntityVisualMetrics.shadowVerticalCenter(model),
        CHAN_STATIC,
        clipMinPx,
        clipMaxPx,
        clipMinPy,
        clipMaxPy);
  }

  private @Nullable PixelBounds stampShadow(
      float posX,
      float posY,
      float diameter,
      float opacity,
      float verticalCenter,
      int channel,
      int clipMinPx,
      int clipMaxPx,
      int clipMinPy,
      int clipMaxPy) {
    ShadowFootprint footprint = computeFootprint(posX, posY, diameter, verticalCenter, SHADOW_STAMP_MARGIN);
    PixelBounds clipped = footprint.bounds().intersect(clipMinPx, clipMaxPx, clipMinPy, clipMaxPy);
    if (clipped == null) {
      return null;
    }

    float radius = footprint.radius();
    float radiusSq = radius * radius;
    float invRadius = 1.0f / radius;
    float invDiameter = 1.0f / diameter;
    float centerX = footprint.centerX();
    float centerY = footprint.centerY();

    for (int py = clipped.minPy(); py <= clipped.maxPy(); py++) {
      float wy = (py + 0.5f) * texelsToMeters;
      float dy = wy - centerY;
      float dySq = dy * dy;
      float trunkDy = wy - posY;
      float trunkDySq = trunkDy * trunkDy;
      int rowOffset = py * RESOLUTION;

      for (int px = clipped.minPx(); px <= clipped.maxPx(); px++) {
        float wx = (px + 0.5f) * texelsToMeters;
        float dx = wx - centerX;
        float distSq = dx * dx + dySq;

        float falloff = 0.0f;
        if (distSq < radiusSq) {
          float dist = (float) Math.sqrt(distSq);
          float u = dist * invRadius;
          falloff = (1.0f - u) * (1.0f - u) * (1.0f + 2.0f * u) * CANOPY_FALLOFF_WEIGHT;
        }

        float trunkDx = wx - posX;
        float trunkDistSq = trunkDx * trunkDx + trunkDySq;
        float contactDist = (float) Math.sqrt(trunkDistSq) * invDiameter;
        float contactAlpha =
            (float) Math.exp(-contactDist * contactDist * CONTACT_SHADOW_DECAY) * CONTACT_SHADOW_WEIGHT;

        float combined = Math.max(falloff, contactAlpha);
        if (combined > MIN_SHADOW_THRESHOLD) {
          float val = combined * opacity;
          int index = (rowOffset + px) * CHANNELS + channel;
          float current = pixels[index];
          pixels[index] = current + val * (1.0f - current);
        }
      }
    }
    return clipped;
  }

  private void clearChannel(PixelBounds bounds, int channel) {
    for (int y = bounds.minPy(); y <= bounds.maxPy(); y++) {
      int rowOffset = y * RESOLUTION;
      for (int x = bounds.minPx(); x <= bounds.maxPx(); x++) {
        pixels[(rowOffset + x) * CHANNELS + channel] = 0.0f;
      }
    }
  }

  private ShadowFootprint computeFootprint(float posX, float posY, float diameter, float verticalCenter, float margin) {
    float radius = 0.5f * diameter;
    float offsetScale = SHADOW_OFFSET_FACTOR * verticalCenter * diameter;
    float centerX = posX + LIGHT_DIR_X * offsetScale;
    float centerY = posY + LIGHT_DIR_Y * offsetScale;

    float minX = Math.min(centerX - radius, posX) - margin;
    float maxX = Math.max(centerX + radius, posX) + margin;
    float minY = Math.min(centerY - radius, posY) - margin;
    float maxY = Math.max(centerY + radius, posY) + margin;

    int minPx = Math.clamp((int) Math.floor(minX * metersToTexels), 0, RESOLUTION - 1);
    int maxPx = Math.clamp((int) Math.ceil(maxX * metersToTexels), 0, RESOLUTION - 1);
    int minPy = Math.clamp((int) Math.floor(minY * metersToTexels), 0, RESOLUTION - 1);
    int maxPy = Math.clamp((int) Math.ceil(maxY * metersToTexels), 0, RESOLUTION - 1);

    return new ShadowFootprint(centerX, centerY, radius, new PixelBounds(minPx, maxPx, minPy, maxPy));
  }

  private void uploadRegion(PixelBounds bounds) {
    int minPx = bounds.minPx();
    int minPy = bounds.minPy();
    int width = bounds.width();
    int height = bounds.height();

    float[] subPixels = new float[width * height * CHANNELS];
    for (int y = 0; y < height; y++) {
      System.arraycopy(
          pixels, ((minPy + y) * RESOLUTION + minPx) * CHANNELS, subPixels, y * width * CHANNELS, width * CHANNELS);
    }
    regionUploader.upload(minPx, minPy, width, height, subPixels);
  }

  private void forEachTree(AbstractTreeGroup node, Consumer<TreeSupply> consumer) {
    switch (node) {
      case TreeLeaf leaf -> {
        for (TreeSupply tree : leaf.getTrees()) {
          consumer.accept(tree);
        }
      }
      case TreeGroup group -> {
        for (AbstractTreeGroup child : group.children()) {
          forEachTree(child, consumer);
        }
      }
      case TreeSupply supply -> consumer.accept(supply);
    }
  }

  private void forEachOverlappingTree(
      AbstractTreeGroup node, float minX, float maxX, float minY, float maxY, Consumer<TreeSupply> consumer) {
    if (node.bmax_x < minX || node.bmin_x > maxX || node.bmax_y < minY || node.bmin_y > maxY) {
      return;
    }
    switch (node) {
      case TreeLeaf leaf -> {
        for (TreeSupply tree : leaf.getTrees()) {
          consumer.accept(tree);
        }
      }
      case TreeGroup group -> {
        for (AbstractTreeGroup child : group.children()) {
          forEachOverlappingTree(child, minX, maxX, minY, maxY, consumer);
        }
      }
      case TreeSupply supply -> consumer.accept(supply);
    }
  }

  private void forEachElement(AbstractElementNode<Model> node, Consumer<Model> consumer) {
    for (Model element = node.getModels().getFirst(); element != null; element = element.getNext()) {
      consumer.accept(element);
    }
    if (node instanceof ElementNode<Model> elementNode) {
      for (AbstractElementNode<Model> child : elementNode.children()) {
        forEachElement(child, consumer);
      }
    }
  }

  private void forEachOverlappingElement(
      AbstractElementNode<Model> node, float minX, float maxX, float minY, float maxY, Consumer<Model> consumer) {
    if (node.bmax_x < minX || node.bmin_x > maxX || node.bmax_y < minY || node.bmin_y > maxY) {
      return;
    }
    for (Model element = node.getModels().getFirst(); element != null; element = element.getNext()) {
      consumer.accept(element);
    }
    if (node instanceof ElementNode<Model> elementNode) {
      for (AbstractElementNode<Model> child : elementNode.children()) {
        forEachOverlappingElement(child, minX, maxX, minY, maxY, consumer);
      }
    }
  }

  // SceneryModel shadows are rendered dynamically by RenderState.visitSceneryModel.
  private static boolean isStaticShadowCaster(Model model) {
    return model instanceof RockSupply || model instanceof IronSupply || model instanceof Building;
  }

  @Override
  public void close() {
    if (texture != null) {
      texture.close();
    }
  }
}
