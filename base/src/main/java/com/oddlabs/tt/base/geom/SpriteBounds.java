package com.oddlabs.tt.base.geom;

import com.oddlabs.geometry.BoundsData;
import com.oddlabs.util.Utils;
import java.net.URL;
import java.util.Objects;

/// Loads precomputed per-animation bounding boxes from binary sprite assets without skinning or GPU upload.
public final class SpriteBounds {
  private static final int BOUNDS_SLOT = 3;

  private SpriteBounds() {}

  /// Reads and XY-maximizes the precomputed bounding boxes embedded in the sprite resource at `resourcePath`.
  public static BoundingBox[] load(String resourcePath) {
    URL url =
        Objects.requireNonNull(
            SpriteBounds.class.getResource(resourcePath), () -> "Geometry resource not found: " + resourcePath);
    return load(url, resourcePath);
  }

  static BoundingBox[] load(URL url, String sourceName) {
    Object[] spriteData = Utils.loadObject(Object[].class, url);
    return extract(spriteData, sourceName);
  }

  /// Extracts, validates, and XY-maximizes the precomputed bounding boxes from deserialized sprite data.
  public static BoundingBox[] extract(Object[] spriteData, String sourceName) {
    if (spriteData.length <= BOUNDS_SLOT || !(spriteData[BOUNDS_SLOT] instanceof BoundsData[] boundsData)) {
      throw new IllegalStateException("Missing or invalid bounds data in sprite resource: " + sourceName);
    }
    if (boundsData.length == 0) {
      throw new IllegalStateException("Empty bounds data in sprite resource: " + sourceName);
    }
    return fromBoundsData(boundsData);
  }

  private static BoundingBox[] fromBoundsData(BoundsData[] boundsData) {
    BoundingBox[] boxes = new BoundingBox[boundsData.length];
    for (int i = 0; i < boundsData.length; i++) {
      BoundsData bd = boundsData[i];
      BoundingBox box = new BoundingBox(bd.minX(), bd.maxX(), bd.minY(), bd.maxY(), bd.minZ(), bd.maxZ());
      box.maximizeXYPlane();
      boxes[i] = box;
    }
    return boxes;
  }
}
