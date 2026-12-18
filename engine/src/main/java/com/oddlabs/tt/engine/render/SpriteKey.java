package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.base.geom.BoundingBox;
import com.oddlabs.tt.base.geom.BoundsProvider;

/// Render queue key identifying a sprite list and its local bounds.
public record SpriteKey(int key, BoundingBox[] bounds) implements RenderQueueKey, BoundsProvider {}
