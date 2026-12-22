package com.oddlabs.tt.gui;

/// Layout, scroll-offset clamping, and viewport-positioning calculations for {@link PulldownMenu}.
final class PulldownLayout {
  private static final int SCROLL_WHEEL_ITEMS = 2;

  /// Most recent input modality driving pulldown item highlight.
  enum HighlightSource {
    POINTER,
    KEYBOARD
  }

  /// Computed outer menu dimensions, inner viewport height, and scrollbar visibility.
  record Bounds(
      int menuWidth, int menuHeight, int itemWidth, int viewportHeight, int contentHeight, boolean scrollable) {}

  /// Clamped root-space position for an opened pulldown menu.
  record Position(int x, int y) {}

  private PulldownLayout() {}

  static Bounds compute(
      int requestedWidth,
      int naturalItemWidth,
      int contentHeight,
      int bottomCapHeight,
      int topCapHeight,
      int scrollBarWidth,
      int maxMenuHeight) {
    int safeContentHeight = Math.max(0, contentHeight);
    int chromeHeight = Math.max(0, bottomCapHeight) + Math.max(0, topCapHeight);
    int naturalMenuHeight = chromeHeight + safeContentHeight;
    int menuHeight = maxMenuHeight > 0 ? Math.min(naturalMenuHeight, maxMenuHeight) : naturalMenuHeight;
    int viewportHeight = Math.max(0, menuHeight - chromeHeight);
    boolean scrollable = safeContentHeight > viewportHeight;
    int itemWidth = Math.max(Math.max(0, requestedWidth), Math.max(0, naturalItemWidth));
    int menuWidth = scrollable ? itemWidth + Math.max(0, scrollBarWidth) : itemWidth;
    return new Bounds(menuWidth, menuHeight, itemWidth, viewportHeight, safeContentHeight, scrollable);
  }

  static int maxOffset(int contentHeight, int viewportHeight) {
    return Math.max(0, Math.max(0, contentHeight) - Math.max(0, viewportHeight));
  }

  static int clampOffset(int offset, int contentHeight, int viewportHeight) {
    return Math.clamp(offset, 0, maxOffset(contentHeight, viewportHeight));
  }

  static int ensureRangeVisible(
      int currentOffset, int itemTopFromTop, int itemHeight, int contentHeight, int viewportHeight) {
    int clamped = clampOffset(currentOffset, contentHeight, viewportHeight);
    if (viewportHeight <= 0) {
      return clamped;
    }
    int itemBottom = itemTopFromTop + Math.max(0, itemHeight);
    if (itemTopFromTop < clamped || itemHeight >= viewportHeight) {
      return clampOffset(itemTopFromTop, contentHeight, viewportHeight);
    }
    if (itemBottom > clamped + viewportHeight) {
      return clampOffset(itemBottom - viewportHeight, contentHeight, viewportHeight);
    }
    return clamped;
  }

  static float scrollBarRatio(int contentHeight, int viewportHeight) {
    if (contentHeight <= 0 || viewportHeight <= 0) {
      return 1.0f;
    }
    return Math.min(1.0f, viewportHeight / (float) contentHeight);
  }

  static float scrollBarOffset(int offsetY, int contentHeight, int viewportHeight) {
    int max = maxOffset(contentHeight, viewportHeight);
    return max <= 0 ? 0.0f : Math.clamp(offsetY / (float) max, 0.0f, 1.0f);
  }

  static int offsetFromScrollBar(float barOffset, int contentHeight, int viewportHeight) {
    int max = maxOffset(contentHeight, viewportHeight);
    if (max <= 0 || !Float.isFinite(barOffset)) {
      return 0;
    }
    return Math.clamp(Math.round(Math.clamp(barOffset, 0.0f, 1.0f) * max), 0, max);
  }

  static int wheelDelta(int amount, int stepHeight, int viewportHeight) {
    if (amount == 0 || stepHeight <= 0) {
      return 0;
    }
    int maxStep = Math.max(stepHeight, viewportHeight - stepHeight);
    int delta = Math.max(stepHeight, Math.min(SCROLL_WHEEL_ITEMS * stepHeight, maxStep));
    return amount > 0 ? -delta : delta;
  }

  static Position positionForButton(
      int buttonRootX,
      int buttonRootY,
      int buttonHeight,
      int menuWidth,
      int menuHeight,
      int itemYInMenu,
      int itemHeight,
      int rootWidth,
      int rootHeight) {
    int preferredY = Math.round(buttonRootY + (buttonHeight - itemHeight) / 2f - itemYInMenu);
    int maxX = Math.max(0, rootWidth - menuWidth);
    int maxY = Math.max(0, rootHeight - menuHeight);
    return new Position(Math.clamp(buttonRootX, 0, maxX), Math.clamp(preferredY, 0, maxY));
  }

  static Position positionForContextClick(
      int clickX, int clickY, int menuWidth, int menuHeight, int rootWidth, int rootHeight) {
    int maxX = Math.max(0, rootWidth - menuWidth);
    int maxY = Math.max(0, rootHeight - menuHeight);
    return new Position(Math.clamp(clickX, 0, maxX), Math.clamp(clickY - menuHeight, 0, maxY));
  }

  static boolean isItemHighlighted(
      boolean disabled,
      HighlightSource source,
      boolean hasHovered,
      boolean hovered,
      boolean hasActive,
      boolean active,
      boolean chosen) {
    if (disabled) {
      return false;
    }
    if (source == HighlightSource.KEYBOARD) {
      return hasActive ? active : chosen;
    }
    if (hasHovered) {
      return hovered;
    }
    if (hasActive) {
      return active;
    }
    return chosen;
  }
}
