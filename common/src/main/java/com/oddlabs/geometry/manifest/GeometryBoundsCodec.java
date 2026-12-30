package com.oddlabs.geometry.manifest;

import com.oddlabs.util.SerdeMappers;
import io.micronaut.serde.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/// Reflection-free Micronaut Serde codec and validator for {@link GeometryBoundsManifest}.
public final class GeometryBoundsCodec {
  private static final int AXIS_COUNT = 3;
  private static final Pattern LOGICAL_ID_PATTERN = Pattern.compile("^[a-z0-9_]+(/[a-z0-9_]+)+$");
  private static final ObjectMapper MAPPER = SerdeMappers.strictJsonMapper();

  private GeometryBoundsCodec() {}

  /// Validates and serializes `manifest` as JSON to `out`.
  public static void write(OutputStream out, GeometryBoundsManifest manifest) throws IOException {
    validate(manifest, "output");
    try {
      MAPPER.writeValue(out, manifest);
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to serialize geometry bounds manifest", e);
    }
  }

  /// Deserializes and validates a {@link GeometryBoundsManifest} JSON stream from `in`.
  public static GeometryBoundsManifest read(InputStream in, String sourceName) throws IOException {
    GeometryBoundsManifest manifest;
    try {
      manifest = MAPPER.readValue(in, GeometryBoundsManifest.class);
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid geometry bounds manifest in " + sourceName, e);
    }
    if (manifest == null) {
      throw new IOException("Geometry bounds manifest was null in " + sourceName);
    }
    validate(manifest, sourceName);
    return manifest;
  }

  /// Validates and serializes a single {@link GeometryBoundsManifest.ModelBoundsEntry} as compact single-line JSON.
  public static String encodeModelEntry(GeometryBoundsManifest.ModelBoundsEntry entry) throws IOException {
    validateModelEntry("encoded", entry, "output");
    try {
      return MAPPER.writeValueAsString(entry);
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to serialize model bounds entry", e);
    }
  }

  /// Deserializes and validates a single {@link GeometryBoundsManifest.ModelBoundsEntry} from JSON.
  public static GeometryBoundsManifest.ModelBoundsEntry decodeModelEntry(String json, String sourceName)
      throws IOException {
    GeometryBoundsManifest.ModelBoundsEntry entry;
    try {
      entry = MAPPER.readValue(json, GeometryBoundsManifest.ModelBoundsEntry.class);
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid model bounds entry in " + sourceName, e);
    }
    if (entry == null) {
      throw new IOException("Model bounds entry was null in " + sourceName);
    }
    validateModelEntry("decoded", entry, sourceName);
    return entry;
  }

  /// Validates structural and numerical invariants of `manifest`.
  static void validate(GeometryBoundsManifest manifest, String sourceName) throws IOException {
    if (manifest.version() != GeometryBoundsManifest.FORMAT_VERSION) {
      throw new IOException(
          "Unsupported geometry bounds manifest version "
              + manifest.version()
              + " in "
              + sourceName
              + " (expected "
              + GeometryBoundsManifest.FORMAT_VERSION
              + ")");
    }
    if (manifest.models().isEmpty()) {
      throw new IOException("Geometry bounds manifest has no models in " + sourceName);
    }
    for (Map.Entry<String, GeometryBoundsManifest.ModelBoundsEntry> entry : manifest.models().entrySet()) {
      String modelId = entry.getKey();
      if (modelId.isBlank() || !LOGICAL_ID_PATTERN.matcher(modelId).matches()) {
        throw new IOException("Invalid logical model ID '" + modelId + "' in " + sourceName);
      }
      validateModelEntry(modelId, entry.getValue(), sourceName);
    }
  }

  private static void validateModelEntry(
      String modelId, GeometryBoundsManifest.ModelBoundsEntry modelEntry, String sourceName) throws IOException {
    validateBoundsPair("Model '" + modelId + "' in " + sourceName + ": ", modelEntry.min(), modelEntry.max());
    for (Map.Entry<String, GeometryBoundsManifest.AnimationBoundsEntry> animEntry :
        modelEntry.animations().entrySet()) {
      validateAnimation(modelId, animEntry.getKey(), animEntry.getValue(), sourceName);
    }
  }

  private static void validateAnimation(
      String modelId, String animName, GeometryBoundsManifest.AnimationBoundsEntry anim, String sourceName)
      throws IOException {
    String prefix = "Model '" + modelId + "' animation '" + animName + "' in " + sourceName + ": ";
    if (animName.isBlank()) {
      throw new IOException(prefix + "animation name must not be blank");
    }
    if (!Float.isFinite(anim.wpc()) || anim.wpc() <= 0f) {
      throw new IOException(prefix + "wpc must be finite and > 0, got " + anim.wpc());
    }
    validateBoundsPair(prefix, anim.min(), anim.max());
  }

  private static void validateBoundsPair(String prefix, List<Float> min, List<Float> max) throws IOException {
    if (min.size() != AXIS_COUNT || max.size() != AXIS_COUNT) {
      throw new IOException(
          prefix + "min/max must have length " + AXIS_COUNT + ", got " + min.size() + "/" + max.size());
    }
    for (int axis = 0; axis < AXIS_COUNT; axis++) {
      float lo = min.get(axis);
      float hi = max.get(axis);
      if (!Float.isFinite(lo) || !Float.isFinite(hi)) {
        throw new IOException(prefix + "axis " + axis + " bounds must be finite, got [" + lo + ", " + hi + "]");
      }
      if (lo > hi) {
        throw new IOException(prefix + "axis " + axis + " min (" + lo + ") exceeds max (" + hi + ")");
      }
    }
  }
}
