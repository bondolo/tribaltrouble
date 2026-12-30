package com.oddlabs.tt.base.geom;

import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/// Immutable runtime registry of build-computed model and animation bounds loaded from `geometry-bounds.json`.
public final class GeometryBounds {
  private final Map<String, ModelBounds> models;

  /// Bounds and playback metadata for a single named animation clip.
  public record AnimationBounds(String name, GeometryBoundsManifest.PlaybackType type, float wpc, FixedBounds bounds) {}

  /// Default/idle bounding box and optional name-keyed animation bounds for a single logical model ID.
  public record ModelBounds(FixedBounds defaultBounds, Map<String, AnimationBounds> animations) {
    public ModelBounds {
      animations = animations.isEmpty() ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(animations));
    }

    public ModelBounds(FixedBounds defaultBounds) {
      this(defaultBounds, Map.of());
    }
  }

  private GeometryBounds(Map<String, ModelBounds> models) {
    this.models = Collections.unmodifiableMap(new TreeMap<>(models));
  }

  /// Returns whether `logicalId` matches the canonical lowercase `<group>/<name>[/...]` model ID format.
  public static boolean isValidLogicalId(String logicalId) {
    return GeometryBoundsManifest.isValidLogicalId(logicalId);
  }

  /// Loads a fresh bounds registry from the bundled classpath resource at `/data/geometry-bounds.json`.
  public static GeometryBounds load() throws IOException {
    return loadFromResource(GeometryBoundsManifest.RESOURCE_PATH);
  }

  /// Loads and validates a bounds registry from the classpath resource at `resourcePath`.
  public static GeometryBounds loadFromResource(String resourcePath) throws IOException {
    try (InputStream in = GeometryBounds.class.getResourceAsStream(resourcePath)) {
      if (in == null) {
        throw new IOException("Geometry bounds resource not found: " + resourcePath);
      }
      return load(in, resourcePath);
    }
  }

  /// Loads and validates a bounds registry from `in`.
  public static GeometryBounds load(InputStream in, String sourceName) throws IOException {
    GeometryBoundsManifest manifest = GeometryBoundsCodec.read(in, sourceName);
    Map<String, ModelBounds> converted = new TreeMap<>();
    for (Map.Entry<String, GeometryBoundsManifest.ModelBoundsEntry> entry : manifest.models().entrySet()) {
      GeometryBoundsManifest.ModelBoundsEntry rawModel = entry.getValue();
      FixedBounds defaultBounds = toFixedBounds(rawModel.min(), rawModel.max());
      Map<String, AnimationBounds> animMap = new TreeMap<>();
      for (Map.Entry<String, GeometryBoundsManifest.AnimationBoundsEntry> animEntry :
          rawModel.animations().entrySet()) {
        String animName = animEntry.getKey();
        GeometryBoundsManifest.AnimationBoundsEntry rawAnim = animEntry.getValue();
        animMap.put(
            animName,
            new AnimationBounds(animName, rawAnim.type(), rawAnim.wpc(), toFixedBounds(rawAnim.min(), rawAnim.max())));
      }
      converted.put(entry.getKey(), new ModelBounds(defaultBounds, animMap));
    }
    return new GeometryBounds(converted);
  }

  private static FixedBounds toFixedBounds(List<Float> min, List<Float> max) {
    return new FixedBounds(min.get(0), max.get(0), min.get(1), max.get(1), min.get(2), max.get(2));
  }

  /// Returns the {@link ModelBounds} registered for `logicalId`, or throws if blank or missing.
  public ModelBounds model(String logicalId) {
    if (logicalId.isBlank()) {
      throw new IllegalArgumentException("Geometry model ID must not be blank");
    }
    ModelBounds entry = models.get(logicalId);
    if (entry == null) {
      throw new IllegalArgumentException("Unknown geometry model ID: " + logicalId);
    }
    return entry;
  }

  /// Returns an unmodifiable singleton list containing the default/idle bounding box for `logicalId`.
  public List<FixedBounds> bounds(String logicalId) {
    return List.of(model(logicalId).defaultBounds());
  }

  /// Returns the default/idle bounding box for `logicalId`.
  public FixedBounds firstBounds(String logicalId) {
    return model(logicalId).defaultBounds();
  }

  /// Returns the unmodifiable sorted set of logical model IDs in this registry.
  public Set<String> modelIds() {
    return models.keySet();
  }
}
