package com.oddlabs.tt.procedural.landscape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.SupplyPlacement;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Tests procedural landscape generation, resource distribution, and terrain blending.
@NullMarked
final class LandscapeTest {

  @Test
  void testLandscapeGenerationNative() {
    IslandConfig config = new IslandConfig(Terrain.NATIVE, 256, 0.5f, 0.5f, 0.5f, 42);

    ProceduralLandscape landscape = new ProceduralLandscape(2, config, 5, 0.5f);
    assertNotNull(landscape.heightmap());
    assertTrue(landscape.heightmap().length > 0);
    assertNotNull(landscape.trees());
    assertNotNull(landscape.palmTrees());
    assertNotNull(landscape.rocks());
    assertNotNull(landscape.iron());
    assertNotNull(landscape.startingLocations());
    assertEquals(2, landscape.startingLocations().size());
  }

  @Test
  void testLandscapeGenerationViking() {
    IslandConfig config = new IslandConfig(Terrain.VIKING, 256, 0.5f, 0.5f, 0.5f, 123);

    ProceduralLandscape landscape = new ProceduralLandscape(2, config, 5, 0.5f);
    assertNotNull(landscape.heightmap());
    assertTrue(landscape.heightmap().length > 0);
    assertNotNull(landscape.trees());
    assertNotNull(landscape.palmTrees());
    assertNotNull(landscape.rocks());
    assertNotNull(landscape.iron());
    assertNotNull(landscape.startingLocations());
    assertEquals(2, landscape.startingLocations().size());
  }

  @Test
  void testNativeIsland1SupplyPlacementModes() {
    IslandConfig nativeIsland1 = new IslandConfig(Terrain.VIKING, 256, 0.75f, 1.0f, 0.5f, 1);

    Landscape legacy = new IslandGenerator(nativeIsland1, true).generate(3, 41, 0f);
    assertTrue(legacy.iron().contains(new SupplyPlacement(51, 95)));
    assertTrue(legacy.iron().contains(new SupplyPlacement(49, 97)));
    assertTrue(legacy.rocks().contains(new SupplyPlacement(49, 96)));

    Landscape modern = new IslandGenerator(nativeIsland1, false).generate(3, 41, 0f);
    assertFalse(modern.iron().contains(new SupplyPlacement(51, 95)));
    assertTrue(modern.iron().contains(new SupplyPlacement(87, 27)));
    assertTrue(modern.iron().contains(new SupplyPlacement(49, 97)));
    assertTrue(modern.rocks().contains(new SupplyPlacement(49, 96)));

    Landscape defaulted = new IslandGenerator(nativeIsland1).generate(3, 41, 0f);
    Landscape expected = AppConfig.LEGACY_DETERMINISTIC ? legacy : modern;
    assertEquals(expected.iron(), defaulted.iron());
    assertEquals(expected.rocks(), defaulted.rocks());
  }

  @Test
  void testNativeIsland4LegacyPlacementKeepsTowerFootprintsClear() {
    IslandConfig nativeIsland4 = new IslandConfig(Terrain.VIKING, 512, 0.8f, 0.8f, 0.8f, 19 * 19);

    Landscape legacy = new IslandGenerator(nativeIsland4, true).generate(3, 41, 0f);
    assertFalse(isOccupied(legacy, 165, 166));
    assertFalse(isOccupied(legacy, 173, 175));
  }

  @Test
  void testInvalidMetersPerWorldThrows() {
    IslandConfig invalid = new IslandConfig(Terrain.NATIVE, 128, 0.5f, 0.5f, 0.5f, 1);
    assertThrows(IllegalArgumentException.class, () -> new ProceduralLandscape(2, invalid, 5, 0f));
  }

  private static boolean isOccupied(Landscape landscape, int x, int y) {
    return landscape.trees().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.palmTrees().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.rocks().stream().anyMatch(p -> p.x() == x && p.y() == y)
        || landscape.iron().stream().anyMatch(p -> p.x() == x && p.y() == y);
  }
}
