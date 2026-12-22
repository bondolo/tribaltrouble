package com.oddlabs.tt.base.geom;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/// Immutable runtime registry of build-computed per-model animation bounds loaded from `geometry-bounds.json`.
public final class GeometryBounds {
  private final Map<String, ModelBounds> models;

  /// Bounds and playback metadata for a single animation clip.
  public record AnimationBounds(String name, AnimationInfo.AnimationType type, float wpc, FixedBounds bounds) {}

  /// All animation bounds for a single logical model ID.
  public record ModelBounds(List<AnimationBounds> animations, List<FixedBounds> bounds) {
    public ModelBounds {
      animations = List.copyOf(animations);
      bounds = List.copyOf(bounds);
    }

    public ModelBounds(List<AnimationBounds> animations) {
      this(animations, animations.stream().map(AnimationBounds::bounds).toList());
    }
  }

  private GeometryBounds(Map<String, ModelBounds> models) {
    this.models = Collections.unmodifiableMap(new TreeMap<>(models));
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
      List<AnimationBounds> animations =
          entry.getValue().animations().stream()
              .map(anim -> {
                List<Float> min = anim.min();
                List<Float> max = anim.max();
                var bounds = new FixedBounds(min.get(0), max.get(0), min.get(1), max.get(1), min.get(2), max.get(2));
                return new AnimationBounds(anim.name(), anim.type(), anim.wpc(), bounds);
              })
              .toList();
      converted.put(entry.getKey(), new ModelBounds(animations));
    }
    return new GeometryBounds(converted);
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

  /// Returns the unmodifiable per-animation bounds list for `logicalId`.
  public List<FixedBounds> bounds(String logicalId) {
    return model(logicalId).bounds();
  }

  /// Returns the first animation's bounds for `logicalId`.
  public FixedBounds firstBounds(String logicalId) {
    return model(logicalId).bounds().getFirst();
  }

  /// Returns the unmodifiable sorted set of logical model IDs in this registry.
  public Set<String> modelIds() {
    return models.keySet();
  }
}
