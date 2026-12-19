package com.oddlabs.tt.simulation.landscape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link Landscape} default behavior.
@NullMarked
final class LandscapeTest {

  @Test
  void testLandscapeDefaultPlantsReturnsArrayOfEmptyLists() {
    Landscape landscape = FlatLandscape.create(64);
    var plants = landscape.plants();
    assertNotNull(plants);
    assertEquals(Landscape.NUM_PLANT_TYPES, plants.length);
    for (int i = 0; i < Landscape.NUM_PLANT_TYPES; i++) {
      assertNotNull(plants[i]);
      assertTrue(plants[i].isEmpty());
    }
  }
}
