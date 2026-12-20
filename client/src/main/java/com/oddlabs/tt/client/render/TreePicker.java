package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup.TreeType;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/// Traverses the world tree spatial hierarchy to collect pickable trees inside a picking frustum.
final class TreePicker {
  private static final float SELECTION_RADIUS = 1.5f;

  private final List<FixedBounds> treeBounds;

  TreePicker(GeometryBounds geometry) {
    this.treeBounds = loadTreeBounds(geometry);
  }

  private static List<FixedBounds> loadTreeBounds(GeometryBounds geometry) {
    TreeType[] types = TreeType.values();
    FixedBounds[] loaded = new FixedBounds[types.length];
    BoundingBox combined = new BoundingBox();
    for (TreeType type : types) {
      combined.setBounds(geometry.firstBounds(TreeRenderer.trunkModelId(type)));
      combined.expandBounds(geometry.firstBounds(TreeRenderer.crownModelId(type)));
      combined.expandBoundsZ(0f);
      loaded[type.ordinal()] = combined.toFixedBounds();
    }
    return List.of(loaded);
  }

  FixedBounds modelBounds(TreeType type) {
    return treeBounds.get(type.ordinal());
  }

  void pick(World world, CameraState camera, List<TreeSupply> results) {
    FrustumIntersection frustum = camera.getFrustum();
    Matrix4f scratch = new Matrix4f();
    TreeTraversal.visit(
        world.getTreeRoot(),
        camera,
        (tree, fullyInside) -> {
          if (tree.isDead()) {
            return;
          }
          FixedBounds modelBounds = modelBounds(tree.getTreeType());
          if (fullyInside || inFrustum(tree, modelBounds, frustum, scratch)) {
            results.add(tree);
          }
        });
  }

  private static boolean inFrustum(TreeSupply tree, FixedBounds source, FrustumIntersection frustum, Matrix4f matrix) {
    TreeTransform.compute(tree, matrix);
    float minZ = matrix.m32();
    float maxZ = minZ;
    float m02 = matrix.m02();
    if (m02 > 0f) {
      minZ += m02 * source.minX();
      maxZ += m02 * source.maxX();
    } else {
      minZ += m02 * source.maxX();
      maxZ += m02 * source.minX();
    }
    float m12 = matrix.m12();
    if (m12 > 0f) {
      minZ += m12 * source.minY();
      maxZ += m12 * source.maxY();
    } else {
      minZ += m12 * source.maxY();
      maxZ += m12 * source.minY();
    }
    float m22 = matrix.m22();
    if (m22 > 0f) {
      minZ += m22 * source.minZ();
      maxZ += m22 * source.maxZ();
    } else {
      minZ += m22 * source.maxZ();
      maxZ += m22 * source.minZ();
    }
    float posX = tree.getPositionX();
    float posY = tree.getPositionY();
    float heightScale = tree.getTreeType().pickHeightScale();
    return frustum.testAab(
        posX - SELECTION_RADIUS,
        posY - SELECTION_RADIUS,
        minZ,
        posX + SELECTION_RADIUS,
        posY + SELECTION_RADIUS,
        minZ + (maxZ - minZ) * heightScale);
  }
}
