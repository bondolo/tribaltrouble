package com.oddlabs.tt.engine.resource;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// Preferred 3D geometry container format when both `.glb` and `.binsprite` exist for a logical model ID.
public enum GeometryFormatPreference {
  PREFER_GLB(GeometryFormat.GLB, GeometryFormat.BINSPRITE),
  PREFER_BINSPRITE(GeometryFormat.BINSPRITE, GeometryFormat.GLB);

  public static final String SYSTEM_PROPERTY = "tt.geometry.prefer";

  private final GeometryFormat preferred;
  private final GeometryFormat fallback;

  GeometryFormatPreference(GeometryFormat preferred, GeometryFormat fallback) {
    this.preferred = preferred;
    this.fallback = fallback;
  }

  public GeometryFormat preferred() {
    return preferred;
  }

  public GeometryFormat fallback() {
    return fallback;
  }

  public GeometryFormatPreference toggle() {
    return this == PREFER_GLB ? PREFER_BINSPRITE : PREFER_GLB;
  }

  /// Resolves the preference from `-Dtt.geometry.prefer=glb|binsprite`, defaulting to {@link #PREFER_GLB}.
  public static GeometryFormatPreference fromSystemProperty() {
    return parse(System.getProperty(SYSTEM_PROPERTY));
  }

  public static GeometryFormatPreference parse(@Nullable String rawValue) {
    if (rawValue == null || rawValue.isBlank()) {
      return PREFER_GLB;
    }
    return switch (rawValue.trim().toLowerCase(Locale.ROOT)) {
      case "binsprite", "bin", "legacy" -> PREFER_BINSPRITE;
      case "glb", "gltf" -> PREFER_GLB;
      default ->
          throw new IllegalArgumentException(
              "Unsupported " + SYSTEM_PROPERTY + " value '" + rawValue + "' (expected 'glb' or 'binsprite')");
    };
  }
}
