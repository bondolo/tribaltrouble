package com.oddlabs.tt.client.camera;

/// Coordinates inner-border edge scrolling, bounded outer-window halo scrolling, and short coast-out decay.
final class EdgeScrollController {
  static final int FULLSCREEN_SCROLL_BUFFER = GameCamera.SCROLL_BUFFER;
  static final int WINDOWED_SCROLL_BUFFER = 16;
  static final float OUTER_HALO_PX = 64f;
  static final float COAST_DECAY_SECONDS = 0.18f;

  private float scrollX;
  private float scrollY;
  private float coastBaseX;
  private float coastBaseY;
  private float coastRemainingSeconds;
  private boolean activeEdgeScroll;
  private boolean haloArmed;
  private boolean inHalo;

  float getScrollX() {
    return scrollX;
  }

  float getScrollY() {
    return scrollY;
  }

  boolean isActive() {
    return activeEdgeScroll;
  }

  boolean isCoasting() {
    return !activeEdgeScroll && coastRemainingSeconds > 0f;
  }

  void reset() {
    scrollX = 0f;
    scrollY = 0f;
    coastBaseX = 0f;
    coastBaseY = 0f;
    coastRemainingSeconds = 0f;
    activeEdgeScroll = false;
    haloArmed = false;
    inHalo = false;
  }

  void cancelCoast() {
    if (coastRemainingSeconds > 0f) {
      coastRemainingSeconds = 0f;
      coastBaseX = 0f;
      coastBaseY = 0f;
      if (!activeEdgeScroll) {
        scrollX = 0f;
        scrollY = 0f;
      }
    }
  }

  static int scrollBuffer(boolean fullscreen) {
    return fullscreen ? FULLSCREEN_SCROLL_BUFFER : WINDOWED_SCROLL_BUFFER;
  }

  static boolean isInOuterHalo(float relX, float relY, int logicalWidth, int logicalHeight) {
    if (logicalWidth <= 0 || logicalHeight <= 0) {
      return false;
    }
    return relY >= 0f
        && relY < logicalHeight + OUTER_HALO_PX
        && relX >= -OUTER_HALO_PX
        && relX < logicalWidth + OUTER_HALO_PX
        && (relX < 0f || relX >= logicalWidth || relY >= logicalHeight);
  }

  private void setNormalizedDirection(float dx, float dy) {
    float lengthSq = dx * dx + dy * dy;
    if (lengthSq > 0f) {
      float invLength = 1f / (float) Math.sqrt(lengthSq);
      scrollX = dx * invLength;
      scrollY = dy * invLength;
    } else {
      scrollX = 0f;
      scrollY = 0f;
    }
  }

  boolean update(
      boolean windowActive,
      boolean mouseFocused,
      boolean fullscreen,
      boolean selecting,
      int viewX,
      int viewY,
      int viewWidth,
      int viewHeight,
      boolean hasGlobalMouse,
      float globalRelX,
      float globalRelY,
      int logicalWidth,
      int logicalHeight) {
    if (!windowActive) {
      reset();
      return false;
    }
    if (selecting) {
      activeEdgeScroll = false;
      inHalo = false;
      haloArmed = mouseFocused;
      coastRemainingSeconds = 0f;
      coastBaseX = 0f;
      coastBaseY = 0f;
      scrollX = 0f;
      scrollY = 0f;
      return false;
    }
    if (mouseFocused) {
      haloArmed = true;
      inHalo = false;
      coastRemainingSeconds = 0f;
      coastBaseX = 0f;
      coastBaseY = 0f;
      int buffer = scrollBuffer(fullscreen);
      if (viewWidth > 0
          && viewHeight > 0
          && (viewX < buffer || viewY < buffer || viewX > viewWidth - 1 - buffer || viewY > viewHeight - 1 - buffer)) {
        boolean started = !activeEdgeScroll;
        activeEdgeScroll = true;
        setNormalizedDirection(viewX - viewWidth / 2f, viewY - viewHeight / 2f);
        return started;
      }
      activeEdgeScroll = false;
      scrollX = 0f;
      scrollY = 0f;
      return false;
    }
    if (!fullscreen
        && (haloArmed || inHalo)
        && hasGlobalMouse
        && isInOuterHalo(globalRelX, globalRelY, logicalWidth, logicalHeight)) {
      inHalo = true;
      float clampedX = Math.clamp(globalRelX, 0f, logicalWidth - 1f);
      float clampedY = Math.clamp(globalRelY, 0f, logicalHeight - 1f);
      float dx = clampedX - logicalWidth / 2f;
      float dy = (logicalHeight / 2f) - clampedY;
      boolean started = !activeEdgeScroll;
      activeEdgeScroll = true;
      coastRemainingSeconds = 0f;
      coastBaseX = 0f;
      coastBaseY = 0f;
      setNormalizedDirection(dx, dy);
      return started;
    }
    haloArmed = false;
    inHalo = false;
    if (activeEdgeScroll) {
      coastBaseX = scrollX;
      coastBaseY = scrollY;
      coastRemainingSeconds = COAST_DECAY_SECONDS;
      activeEdgeScroll = false;
    }
    return false;
  }

  void advanceCoast(float dt) {
    if (activeEdgeScroll || coastRemainingSeconds <= 0f) {
      return;
    }
    coastRemainingSeconds = Math.max(0f, coastRemainingSeconds - Math.max(0f, dt));
    if (coastRemainingSeconds <= 0f) {
      coastBaseX = 0f;
      coastBaseY = 0f;
      scrollX = 0f;
      scrollY = 0f;
    } else {
      float ratio = coastRemainingSeconds / COAST_DECAY_SECONDS;
      scrollX = coastBaseX * ratio;
      scrollY = coastBaseY * ratio;
    }
  }
}
