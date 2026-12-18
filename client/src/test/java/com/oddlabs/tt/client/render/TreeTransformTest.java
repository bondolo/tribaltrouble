package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup.TreeType;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.List;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies deterministic tree transform computation, placement height, and scale bounds in {@link TreeTransform}.
@NullMarked
final class TreeTransformTest {
  private static World createWorld() {
    Landscape landscape = FlatLandscape.create(64);
    WorldParameters worldParams = new WorldParameters("1", 5, 20);
    List<PlayerInfo> playerInfos = List.of(new PlayerInfo(0, Tribe.VIKINGS, "Player"));
    Color.Linear[] playerColors = {new Color.Linear(1f, 0f, 0f, 1f)};
    return new World(worldParams, landscape, PlayerConfig.from(playerInfos, playerColors));
  }

  private static float axisLength(float x, float y, float z) {
    return (float) Math.sqrt(x * x + y * y + z * z);
  }

  @Test
  void computesDeterministicTransformsWithExpectedTranslationAndScaleBounds() {
    World worldA = createWorld();
    World worldB = createWorld();

    for (TreeType type : TreeType.values()) {
      int gridX = 10 + type.ordinal() * 6;
      int gridY = 14 + type.ordinal() * 6;
      float x = UnitGrid.coordinateFromGrid(gridX);
      float y = UnitGrid.coordinateFromGrid(gridY);

      TreeSupply treeA = worldA.getTreeRoot().spawnTree(worldA, type, x, y);
      TreeSupply treeB = worldB.getTreeRoot().spawnTree(worldB, type, x, y);

      Matrix4f mA = TreeTransform.create(treeA);
      Matrix4f mB = new Matrix4f();
      TreeTransform.compute(treeB, mB);
      assertEquals(mA, mB);

      assertEquals(treeA.getPositionX(), mA.m30(), 1e-5f);
      assertEquals(treeA.getPositionY(), mA.m31(), 1e-5f);
      assertEquals(5f, mA.m32(), 1e-5f);
      assertEquals(0f, mA.m02(), 1e-6f);
      assertEquals(0f, mA.m12(), 1e-6f);
      assertEquals(0f, mA.m20(), 1e-6f);
      assertEquals(0f, mA.m21(), 1e-6f);

      float minExpected = type == TreeType.JUNGLE ? 0.65f : 0.90f;
      float maxExpected = type == TreeType.JUNGLE ? 1.10f : 1.60f;
      float sx = axisLength(mA.m00(), mA.m01(), mA.m02());
      float sy = axisLength(mA.m10(), mA.m11(), mA.m12());
      float sz = mA.m22();

      assertTrue(sx >= minExpected - 1e-5f && sx <= maxExpected + 1e-5f);
      assertTrue(sy >= minExpected - 1e-5f && sy <= maxExpected + 1e-5f);
      assertTrue(sz >= minExpected - 1e-5f && sz <= maxExpected + 1e-5f);
    }

    TreeSupply first =
        worldA
            .getTreeRoot()
            .spawnTree(worldA, TreeType.OAK, UnitGrid.coordinateFromGrid(30), UnitGrid.coordinateFromGrid(30));
    TreeSupply second =
        worldA
            .getTreeRoot()
            .spawnTree(worldA, TreeType.OAK, UnitGrid.coordinateFromGrid(34), UnitGrid.coordinateFromGrid(30));
    assertNotEquals(TreeTransform.create(first), TreeTransform.create(second));
  }
}
