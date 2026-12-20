package com.oddlabs.tt.base.geom;

import com.oddlabs.tt.base.global.AppConfig;
import org.joml.FrustumIntersection;
import org.joml.Intersectionf;
import org.joml.Vector2f;

/// Read-only view of a 3D axis-aligned bounding box shared by fixed asset bounds and mutable spatial boxes.
public sealed interface Bounds permits FixedBounds, BoundingBox {

  float minX();

  float maxX();

  float minY();

  float maxY();

  float minZ();

  float maxZ();

  default boolean isValid() {
    return minX() <= maxX() && minY() <= maxY() && minZ() <= maxZ();
  }

  default boolean contains(Bounds other) {
    if (AppConfig.LEGACY_DETERMINISTIC) {
      // Legacy simulation containment used an asymmetric strict inequality on minimum planes
      // (other.bmin > this.bmin), excluding boundary-coincident models. Preserved for bit-exact
      // legacy deterministic replay parity.
      return other.maxX() <= maxX()
          && other.minX() > minX()
          && other.maxY() <= maxY()
          && other.minY() > minY()
          && other.maxZ() <= maxZ()
          && other.minZ() > minZ();
    }
    // Modern containment uses inclusive checks on all planes to ensure reflexivity (a box contains
    // itself), align with standard AABB conventions and ElementNode.doInsertElement partition
    // logic, and avoid spurious tree reinsertions for boundary models.
    return other.maxX() <= maxX()
        && other.minX() >= minX()
        && other.maxY() <= maxY()
        && other.minY() >= minY()
        && other.maxZ() <= maxZ()
        && other.minZ() >= minZ();
  }

  default float getCX() {
    return (maxX() + minX()) * 0.5f;
  }

  default float getCY() {
    return (maxY() + minY()) * 0.5f;
  }

  default float getCZ() {
    return (maxZ() + minZ()) * 0.5f;
  }

  default boolean testFrustum(FrustumIntersection frustum) {
    return frustum.testAab(minX(), minY(), minZ(), maxX(), maxY(), maxZ());
  }

  /// Tests this bounding box against `frustum`.
  ///
  /// @return culling plane index (`>= 0`) if outside, {@link FrustumIntersection#INSIDE} (`-2`) if inside, or {@link
  ///   FrustumIntersection#INTERSECT} (`-1`) if intersecting
  default int intersectFrustum(FrustumIntersection frustum) {
    return frustum.intersectAab(minX(), minY(), minZ(), maxX(), maxY(), maxZ());
  }

  /// Tests whether a ray intersects this bounding box, storing `(tNear, tFar)` in `result` on intersection.
  default boolean intersectsRay(
      float originX, float originY, float originZ, float dirX, float dirY, float dirZ, Vector2f result) {
    return Intersectionf.intersectRayAab(
        originX, originY, originZ, dirX, dirY, dirZ, minX(), minY(), minZ(), maxX(), maxY(), maxZ(), result);
  }

  /// Returns an immutable snapshot of these bounds.
  default FixedBounds toFixedBounds() {
    return FixedBounds.from(this);
  }
}
