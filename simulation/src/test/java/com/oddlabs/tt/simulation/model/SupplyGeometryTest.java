package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies asset-backed {@link SupplyGeometry} bounds and supply entity world-bound initialization.
@NullMarked
final class SupplyGeometryTest {

  private static void assertValidSymmetricBounds(List<FixedBounds> boxes, int expectedCount) {
    assertEquals(expectedCount, boxes.size());
    assertThrows(UnsupportedOperationException.class, () -> boxes.add(FixedBounds.EMPTY));
    for (FixedBounds box : boxes) {
      assertTrue(box.isValid());
      assertEquals(-box.minX(), box.maxX(), 1e-6f);
      assertEquals(-box.minY(), box.maxY(), 1e-6f);
      assertEquals(box.maxX(), box.maxY(), 1e-6f);
      assertTrue(box.maxX() > 0f);
      assertTrue(box.maxZ() > box.minZ());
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
    FixedBounds local = supply.getLocalBounds().getFirst();
    assertEquals(local.minX() + supply.getPositionX(), supply.bmin_x, 1e-6f);
    assertEquals(local.maxX() + supply.getPositionX(), supply.bmax_x, 1e-6f);
    assertEquals(local.minY() + supply.getPositionY(), supply.bmin_y, 1e-6f);
    assertEquals(local.maxY() + supply.getPositionY(), supply.bmax_y, 1e-6f);
  }
}
