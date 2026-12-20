package com.oddlabs.tt.base.geom;

/// Intrinsically unchanging 3D axis-aligned bounding box extents for static asset data and fixed world volumes.
public record FixedBounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) implements Bounds {
  public static final FixedBounds EMPTY =
      new FixedBounds(
          Float.POSITIVE_INFINITY,
          Float.NEGATIVE_INFINITY,
          Float.POSITIVE_INFINITY,
          Float.NEGATIVE_INFINITY,
          Float.POSITIVE_INFINITY,
          Float.NEGATIVE_INFINITY);

  /// Returns `bounds` directly when already fixed, or captures its current extents as a new {@link FixedBounds}.
  public static FixedBounds from(Bounds bounds) {
    return bounds instanceof FixedBounds fixed
        ? fixed
        : new FixedBounds(bounds.minX(), bounds.maxX(), bounds.minY(), bounds.maxY(), bounds.minZ(), bounds.maxZ());
  }

  /// Returns bounds expanded in the XY plane to enclose any rotation around the Z axis.
  public FixedBounds maximizedXYPlane() {
    float longestX = Math.max(maxX, -minX);
    float longestY = Math.max(maxY, -minY);
    float radius = (float) Math.sqrt(longestX * longestX + longestY * longestY);
    return new FixedBounds(-radius, radius, -radius, radius, minZ, maxZ);
  }

  /// Returns a mutable {@link BoundingBox} initialized with these extents.
  public BoundingBox toMutable() {
    return new BoundingBox(minX, maxX, minY, maxY, minZ, maxZ);
  }

  @Override
  public FixedBounds toFixedBounds() {
    return this;
  }
}
