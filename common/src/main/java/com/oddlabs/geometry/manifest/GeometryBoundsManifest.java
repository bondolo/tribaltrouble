package com.oddlabs.geometry.manifest;

import com.oddlabs.geometry.AnimationInfo;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/// Format-independent manifest of build-computed, XY-maximized per-animation bounding boxes and animation metadata
/// keyed by logical model ID.
@Serdeable
public record GeometryBoundsManifest(int version, Map<String, ModelBoundsEntry> models) {
  public static final int FORMAT_VERSION = 1;
  public static final String RESOURCE_PATH = "/data/geometry-bounds.json";

  public GeometryBoundsManifest {
    models = Collections.unmodifiableMap(new TreeMap<>(models));
  }

  /// Per-model animation bounds and metadata entries.
  @Serdeable
  public record ModelBoundsEntry(List<AnimationBoundsEntry> animations) {
    public ModelBoundsEntry {
      animations = List.copyOf(animations);
    }
  }

  /// XY-maximized axis-aligned bounds and playback metadata for a single animation clip.
  @Serdeable
  public record AnimationBoundsEntry(
      String name, AnimationInfo.AnimationType type, float wpc, List<Float> min, List<Float> max) {
    public AnimationBoundsEntry {
      min = List.copyOf(min);
      max = List.copyOf(max);
    }
  }
}
