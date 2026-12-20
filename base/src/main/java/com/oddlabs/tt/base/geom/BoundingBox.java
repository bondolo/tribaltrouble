package com.oddlabs.tt.base.geom;

import org.joml.Matrix4fc;

/// Mutable world-space bounding volume for dynamic collision detection, frustum culling, and spatial sorting.
public non-sealed class BoundingBox implements Bounds {

  public float bmin_x = Float.POSITIVE_INFINITY;
  public float bmin_y = Float.POSITIVE_INFINITY;
  public float bmin_z = Float.POSITIVE_INFINITY;
  public float bmax_x = Float.NEGATIVE_INFINITY;
  public float bmax_y = Float.NEGATIVE_INFINITY;
  public float bmax_z = Float.NEGATIVE_INFINITY;

  public BoundingBox() {}

  public BoundingBox(Bounds other) {
    setBounds(other);
  }

  public BoundingBox(float bmin_x, float bmax_x, float bmin_y, float bmax_y, float bmin_z, float bmax_z) {
    setBounds(bmin_x, bmax_x, bmin_y, bmax_y, bmin_z, bmax_z);
  }

  @Override
  public final float minX() {
    return bmin_x;
  }

  @Override
  public final float maxX() {
    return bmax_x;
  }

  @Override
  public final float minY() {
    return bmin_y;
  }

  @Override
  public final float maxY() {
    return bmax_y;
  }

  @Override
  public final float minZ() {
    return bmin_z;
  }

  @Override
  public final float maxZ() {
    return bmax_z;
  }

  @Override
  public final FixedBounds toFixedBounds() {
    return new FixedBounds(bmin_x, bmax_x, bmin_y, bmax_y, bmin_z, bmax_z);
  }

  @Override
  public String toString() {
    return "bmx " + bmin_x + " bmy " + bmin_y + " bmz " + bmin_z + " bxx " + bmax_x + " bxy " + bmax_y + " bxz "
        + bmax_z;
  }

  public final void expandBoundsX(float x) {
    if (x < bmin_x) {
      bmin_x = x;
    }
    if (x > bmax_x) {
      bmax_x = x;
    }
  }

  public final void expandBoundsY(float y) {
    if (y < bmin_y) {
      bmin_y = y;
    }
    if (y > bmax_y) {
      bmax_y = y;
    }
  }

  public final void expandBoundsZ(float z) {
    if (z < bmin_z) {
      bmin_z = z;
    }
    if (z > bmax_z) {
      bmax_z = z;
    }
  }

  public final void expandBounds(float bmin_x, float bmax_x, float bmin_y, float bmax_y, float bmin_z, float bmax_z) {
    if (bmin_x < this.bmin_x) this.bmin_x = bmin_x;
    if (bmax_x > this.bmax_x) this.bmax_x = bmax_x;
    if (bmin_y < this.bmin_y) this.bmin_y = bmin_y;
    if (bmax_y > this.bmax_y) this.bmax_y = bmax_y;
    if (bmin_z < this.bmin_z) this.bmin_z = bmin_z;
    if (bmax_z > this.bmax_z) this.bmax_z = bmax_z;
  }

  public final void expandBoundsXY(Bounds other) {
    if (other.minX() < bmin_x) bmin_x = other.minX();
    if (other.maxX() > bmax_x) bmax_x = other.maxX();
    if (other.minY() < bmin_y) bmin_y = other.minY();
    if (other.maxY() > bmax_y) bmax_y = other.maxY();
  }

  public void expandBounds(Bounds other) {
    if (other.minX() < bmin_x) bmin_x = other.minX();
    if (other.maxX() > bmax_x) bmax_x = other.maxX();
    if (other.minY() < bmin_y) bmin_y = other.minY();
    if (other.maxY() > bmax_y) bmax_y = other.maxY();
    if (other.minZ() < bmin_z) bmin_z = other.minZ();
    if (other.maxZ() > bmax_z) bmax_z = other.maxZ();
  }

  public final void resetBounds() {
    this.bmin_x = Float.POSITIVE_INFINITY;
    this.bmin_y = Float.POSITIVE_INFINITY;
    this.bmin_z = Float.POSITIVE_INFINITY;
    this.bmax_x = Float.NEGATIVE_INFINITY;
    this.bmax_y = Float.NEGATIVE_INFINITY;
    this.bmax_z = Float.NEGATIVE_INFINITY;
  }

  public final void setBounds(Bounds other) {
    this.bmin_x = other.minX();
    this.bmax_x = other.maxX();
    this.bmin_y = other.minY();
    this.bmax_y = other.maxY();
    this.bmin_z = other.minZ();
    this.bmax_z = other.maxZ();
  }

  public final void setBounds(float bmin_x, float bmax_x, float bmin_y, float bmax_y, float bmin_z, float bmax_z) {
    this.bmin_x = bmin_x;
    this.bmax_x = bmax_x;
    this.bmin_y = bmin_y;
    this.bmax_y = bmax_y;
    this.bmin_z = bmin_z;
    this.bmax_z = bmax_z;
  }

  /// Sets this bounding box to the minimal axis-aligned bounding box enclosing `source` transformed by affine `matrix`.
  public final void setTransformedBounds(Bounds source, Matrix4fc matrix) {
    float srcMinX = source.minX();
    float srcMaxX = source.maxX();
    float srcMinY = source.minY();
    float srcMaxY = source.maxY();
    float srcMinZ = source.minZ();
    float srcMaxZ = source.maxZ();

    float minX = matrix.m30();
    float maxX = minX;
    float m00 = matrix.m00();
    if (m00 > 0f) {
      minX += m00 * srcMinX;
      maxX += m00 * srcMaxX;
    } else {
      minX += m00 * srcMaxX;
      maxX += m00 * srcMinX;
    }
    float m10 = matrix.m10();
    if (m10 > 0f) {
      minX += m10 * srcMinY;
      maxX += m10 * srcMaxY;
    } else {
      minX += m10 * srcMaxY;
      maxX += m10 * srcMinY;
    }
    float m20 = matrix.m20();
    if (m20 > 0f) {
      minX += m20 * srcMinZ;
      maxX += m20 * srcMaxZ;
    } else {
      minX += m20 * srcMaxZ;
      maxX += m20 * srcMinZ;
    }

    float minY = matrix.m31();
    float maxY = minY;
    float m01 = matrix.m01();
    if (m01 > 0f) {
      minY += m01 * srcMinX;
      maxY += m01 * srcMaxX;
    } else {
      minY += m01 * srcMaxX;
      maxY += m01 * srcMinX;
    }
    float m11 = matrix.m11();
    if (m11 > 0f) {
      minY += m11 * srcMinY;
      maxY += m11 * srcMaxY;
    } else {
      minY += m11 * srcMaxY;
      maxY += m11 * srcMinY;
    }
    float m21 = matrix.m21();
    if (m21 > 0f) {
      minY += m21 * srcMinZ;
      maxY += m21 * srcMaxZ;
    } else {
      minY += m21 * srcMaxZ;
      maxY += m21 * srcMinZ;
    }

    float minZ = matrix.m32();
    float maxZ = minZ;
    float m02 = matrix.m02();
    if (m02 > 0f) {
      minZ += m02 * srcMinX;
      maxZ += m02 * srcMaxX;
    } else {
      minZ += m02 * srcMaxX;
      maxZ += m02 * srcMinX;
    }
    float m12 = matrix.m12();
    if (m12 > 0f) {
      minZ += m12 * srcMinY;
      maxZ += m12 * srcMaxY;
    } else {
      minZ += m12 * srcMaxY;
      maxZ += m12 * srcMinY;
    }
    float m22 = matrix.m22();
    if (m22 > 0f) {
      minZ += m22 * srcMinZ;
      maxZ += m22 * srcMaxZ;
    } else {
      minZ += m22 * srcMaxZ;
      maxZ += m22 * srcMinZ;
    }

    setBounds(minX, maxX, minY, maxY, minZ, maxZ);
  }

  private float computeXYRadius() {
    float longest_x = Math.max(bmax_x, -bmin_x);
    float longest_y = Math.max(bmax_y, -bmin_y);
    return (float) Math.sqrt(longest_x * longest_x + longest_y * longest_y);
  }

  /// Expands the XY bounds to enclose any rotation of this box in the XY plane.
  public final void maximizeXYPlane() {
    float len = computeXYRadius();

    bmin_x = -len;
    bmax_x = len;
    bmin_y = -len;
    bmax_y = len;
  }
}
