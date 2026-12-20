package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies asset-backed {@link SupplyGeometry} bounds and supply entity world-bound initialization.
@NullMarked
final class SupplyGeometryTest {

  private static void assertValidSymmetricBounds(BoundingBox[] boxes, int expectedCount) {
    assertEquals(expectedCount, boxes.length);
    for (BoundingBox box : boxes) {
      assertTrue(box.isValid());
      assertEquals(-box.bmin_x, box.bmax_x, 1e-6f);
      assertEquals(-box.bmin_y, box.bmax_y, 1e-6f);
      assertEquals(box.bmax_x, box.bmax_y, 1e-6f);
      assertTrue(box.bmax_x > 0f);
      assertTrue(box.bmax_z > box.bmin_z);
    }
  }

  @Test
  void staticSupplyBoundsHaveExpectedCountsAndDimensions() {
    assertValidSymmetricBounds(SupplyGeometry.ROCK_BOUNDS, 1);
    assertSame(SupplyGeometry.ROCK_BOUNDS, SupplyGeometry.IRON_BOUNDS);
    assertValidSymmetricBounds(SupplyGeometry.CHICKEN_BOUNDS, 5);
  }

  @Test
  void suppliesInitializeValidWorldBoundsFromAssets() {
    World world = TestWorlds.flatSinglePlayer(64);
    RockSupply rock = new RockSupply(world, 10, 10, 20f, 20f, false);
    IronSupply iron = new IronSupply(world, 12, 12, 24f, 24f, false);
    RubberGroup group = new RubberGroup(world);
    RubberSupply chicken = new RubberSupply(world, 14, 14, 28f, 28f, group, 20f, 20f);

    assertSame(SupplyGeometry.ROCK_BOUNDS, rock.getLocalBounds());
    assertSame(SupplyGeometry.IRON_BOUNDS, iron.getLocalBounds());
    assertSame(SupplyGeometry.CHICKEN_BOUNDS, chicken.getLocalBounds());
    assertTrue(rock.isValid());
    assertTrue(iron.isValid());
    assertTrue(chicken.isValid());
    assertWorldXYMatchesLocal(rock);
    assertWorldXYMatchesLocal(iron);
    assertWorldXYMatchesLocal(chicken);
  }

  private static void assertWorldXYMatchesLocal(SupplyModel supply) {
    BoundingBox local = supply.getLocalBounds()[0];
    assertEquals(local.bmin_x + supply.getPositionX(), supply.bmin_x, 1e-6f);
    assertEquals(local.bmax_x + supply.getPositionX(), supply.bmax_x, 1e-6f);
    assertEquals(local.bmin_y + supply.getPositionY(), supply.bmin_y, 1e-6f);
    assertEquals(local.bmax_y + supply.getPositionY(), supply.bmax_y, 1e-6f);
  }
}
