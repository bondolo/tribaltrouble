package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.util.Color;

/// Baseline linear dust and soil colors for each [Terrain] type.
public final class TerrainDustColors {
  private static final Color.Linear NATIVE_SAND_COLOR = new Color.Standard(0xFF_FF_E6_CC).linear();
  private static final Color.Linear VIKING_SOIL_COLOR = new Color.Standard(0xFF_A6_80_59).linear();

  private TerrainDustColors() {}

  public static Color.Linear forTerrain(Terrain terrain) {
    return switch (terrain) {
      case NATIVE -> NATIVE_SAND_COLOR;
      case VIKING -> VIKING_SOIL_COLOR;
    };
  }
}
