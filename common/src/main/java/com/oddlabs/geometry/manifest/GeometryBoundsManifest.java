package com.oddlabs.geometry.manifest;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.joml.Vector3fc;

/// Format-independent manifest of build-computed, XY-maximized model bounding boxes and optional name-keyed animation
/// clip metadata keyed by logical model ID.
@Serdeable
public record GeometryBoundsManifest(int version, Map<String, ModelBoundsEntry> models) {
  public static final int FORMAT_VERSION = 2;
  public static final String RESOURCE_PATH = "/data/geometry-bounds.json";
  private static final Pattern LOGICAL_ID_PATTERN = Pattern.compile("^[a-z0-9_]+(/[a-z0-9_]+)+$");

  public GeometryBoundsManifest {
    models = Collections.unmodifiableMap(new TreeMap<>(models));
  }

  /// Returns whether `logicalId` matches the canonical lowercase `<group>/<name>[/...]` model ID format.
  public static boolean isValidLogicalId(String logicalId) {
    return LOGICAL_ID_PATTERN.matcher(logicalId).matches();
  }

  /// XY-maximized axis-aligned min/max bounds pair ready for manifest serialization.
  public record AxisBounds(List<Float> min, List<Float> max) {
    /// Computes XY-maximized bounds matching `BoundingBox.maximizeXYPlane()` so rotated world bounds enclose every
    /// orientation.
    public static AxisBounds fromMaximizedXy(Vector3fc rawMin, Vector3fc rawMax) {
      float longestX = Math.max(rawMax.x(), -rawMin.x());
      float longestY = Math.max(rawMax.y(), -rawMin.y());
      float xyRadius = (float) Math.sqrt(longestX * longestX + longestY * longestY);
      return new AxisBounds(List.of(-xyRadius, -xyRadius, rawMin.z()), List.of(xyRadius, xyRadius, rawMax.z()));
    }
  }

  /// Default/idle model bounding box plus optional name-keyed animation clip bounds (`{}` for static meshes).
  @Serdeable
  public record ModelBoundsEntry(List<Float> min, List<Float> max, Map<String, AnimationBoundsEntry> animations) {
    public ModelBoundsEntry {
      min = List.copyOf(min);
      max = List.copyOf(max);
      animations = animations.isEmpty() ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(animations));
    }
  }

  /// Clip playback mode (`LOOP` vs. one-shot `PLAIN`), matching `geometry-bounds.schema.json`.
  @Serdeable
  public enum PlaybackType {
    LOOP,
    PLAIN
  }

  /// XY-maximized axis-aligned bounds and playback metadata for a named animation clip.
  @Serdeable
  public record AnimationBoundsEntry(PlaybackType type, float wpc, List<Float> min, List<Float> max) {
    public AnimationBoundsEntry {
      min = List.copyOf(min);
      max = List.copyOf(max);
    }
  }
}
