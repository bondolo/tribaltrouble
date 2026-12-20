package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.engine.render.SpriteList;

/// Visual definition of a tree, including meshes, shadow properties, and bounds.
record Tree(
    SpriteList trunk,
    SpriteList crown,
    float shadowDiameter,
    float shadowOpacity,
    float shadowVerticalCenter,
    FixedBounds modelBounds) {
  Tree(SpriteList trunk, SpriteList crown, float shadowDiameter, float shadowOpacity, float shadowVerticalCenter) {
    this(
        trunk,
        crown,
        shadowDiameter,
        shadowOpacity,
        shadowVerticalCenter,
        computeModelBounds(trunk.getBounds().getFirst(), crown.getBounds().getFirst()));
  }

  private static FixedBounds computeModelBounds(FixedBounds trunkBounds, FixedBounds crownBounds) {
    BoundingBox box = new BoundingBox();
    box.setBounds(trunkBounds);
    box.expandBounds(crownBounds);
    box.expandBoundsZ(0f);
    return box.toFixedBounds();
  }
}
