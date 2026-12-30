package com.oddlabs.tt.client.render;

import org.jspecify.annotations.Nullable;

/// Client-side visual model exposing clip name, fallback clip index, and animation playback ticks.
interface AnimatedVisualModel extends VisualModel {
  int getAnimation();

  @Nullable String getAnimationName();

  float getAnimationTicks();
}
