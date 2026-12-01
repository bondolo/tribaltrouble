package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.util.Color;
import org.junit.jupiter.api.Test;

/// Unit tests for [TerrainDustColors].
final class TerrainDustColorsTest {

  @Test
  void returnsExpectedLinearColorsPerTerrain() {
    Color.Linear nativeDust = TerrainDustColors.forTerrain(Terrain.NATIVE);
    Color.Linear vikingDust = TerrainDustColors.forTerrain(Terrain.VIKING);

    assertEquals(new Color.Standard(0xFF_FF_E6_CC).linear(), nativeDust);
    assertEquals(new Color.Standard(0xFF_A6_80_59).linear(), vikingDust);
    assertNotEquals(nativeDust, vikingDust);
  }
}
