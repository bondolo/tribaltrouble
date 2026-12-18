package com.oddlabs.tt.simulation.landscape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.BoundsProvider;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link LandscapeGeometry}.
@NullMarked
final class LandscapeGeometryTest {

  @Test
  void testLandscapeGeometryLoading() {
    LandscapeGeometry geometry = new LandscapeGeometry();

    BoundsProvider rockBounds = geometry.getRockBounds();
    assertNotNull(rockBounds);
    BoundingBox[] rockBoxes = rockBounds.bounds();
    assertNotNull(rockBoxes);
    assertTrue(rockBoxes.length > 0);
    assertTrue(rockBoxes[0].isValid());

    BoundsProvider ironBounds = geometry.getIronBounds();
    assertNotNull(ironBounds);
    BoundingBox[] ironBoxes = ironBounds.bounds();
    assertNotNull(ironBoxes);
    assertTrue(ironBoxes.length > 0);
    assertTrue(ironBoxes[0].isValid());

    BoundsProvider chickenBounds = geometry.getChickenBounds();
    assertNotNull(chickenBounds);
    BoundingBox[] chickenBoxes = chickenBounds.bounds();
    assertNotNull(chickenBoxes);
    assertTrue(chickenBoxes.length > 0);

    for (AbstractTreeGroup.TreeType type : AbstractTreeGroup.TreeType.values()) {
      BoundsProvider treeBounds = geometry.getTreeBounds(type);
      assertNotNull(treeBounds);
      BoundingBox[] treeBoxes = treeBounds.bounds();
      assertNotNull(treeBoxes);
      assertEquals(1, treeBoxes.length);
      assertTrue(treeBoxes[0].bmax_z > 0f);
    }
  }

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
