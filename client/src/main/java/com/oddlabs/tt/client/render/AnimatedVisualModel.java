package com.oddlabs.tt.client.render;

/// Client-side visual model exposing clip index and animation playback ticks.
interface AnimatedVisualModel extends VisualModel {
  int getAnimation();

  float getAnimationTicks();
}
