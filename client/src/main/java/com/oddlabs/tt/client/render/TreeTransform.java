package com.oddlabs.tt.client.render;

import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup.TreeType;
import com.oddlabs.tt.simulation.landscape.TreeSupply;
import org.joml.Matrix4f;

/// Computes deterministic visual transform matrices for {@link TreeSupply} instances in the client render layer.
final class TreeTransform {
  private static final float JUNGLE_MIN_SCALE = 0.75f;
  private static final float JUNGLE_SCALE_RANGE = 0.25f;
  private static final float DEFAULT_MIN_SCALE = 1.0f;
  private static final float DEFAULT_SCALE_RANGE = 0.5f;
  private static final float SCALE_JITTER_RANGE = 0.2f;
  private static final float SCALE_JITTER_HALF = 0.1f;

  private TreeTransform() {}

  static Matrix4f create(TreeSupply tree) {
    return compute(tree, new Matrix4f());
  }

  static Matrix4f compute(TreeSupply tree, Matrix4f dest) {
    TreeType type = tree.getTreeType();
    long state = VisualHash.saltType(VisualHash.packInts(tree.getGridX(), tree.getGridY()), type.ordinal() + 1L);
    state = VisualHash.mix64(state);
    float uRot = VisualHash.unitFloat(state);
    state = VisualHash.mix64(state);
    float uBase = VisualHash.unitFloat(state);
    state = VisualHash.mix64(state);
    float uX = VisualHash.unitFloat(state);
    state = VisualHash.mix64(state);
    float uY = VisualHash.unitFloat(state);
    state = VisualHash.mix64(state);
    float uZ = VisualHash.unitFloat(state);

    float minScale = type == TreeType.JUNGLE ? JUNGLE_MIN_SCALE : DEFAULT_MIN_SCALE;
    float scaleRange = type == TreeType.JUNGLE ? JUNGLE_SCALE_RANGE : DEFAULT_SCALE_RANGE;
    float scaleBase = minScale + uBase * scaleRange;
    float sx = scaleBase + (uX * SCALE_JITTER_RANGE - SCALE_JITTER_HALF);
    float sy = scaleBase + (uY * SCALE_JITTER_RANGE - SCALE_JITTER_HALF);
    float sz = scaleBase + (uZ * SCALE_JITTER_RANGE - SCALE_JITTER_HALF);
    float rotation = uRot * (float) (2.0 * Math.PI);

    float x = tree.getPositionX();
    float y = tree.getPositionY();
    float z = tree.getWorld().getHeightMap().getNearestHeight(x, y);
    return dest.translation(x, y, z).scale(sx, sy, sz).rotateZ(rotation);
  }
}
