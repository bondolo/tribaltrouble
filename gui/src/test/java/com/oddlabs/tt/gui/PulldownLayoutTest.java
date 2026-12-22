package com.oddlabs.tt.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies viewport capping, scroll math, and safe positioning in {@link PulldownLayout}.
@NullMarked
final class PulldownLayoutTest {

  @Test
  void computeLeavesFittingMenuUnscrolledWithoutScrollbarWidth() {
    PulldownLayout.Bounds bounds = PulldownLayout.compute(150, 110, 120, 8, 8, 16, 300);
    assertFalse(bounds.scrollable());
    assertEquals(150, bounds.itemWidth());
    assertEquals(150, bounds.menuWidth());
    assertEquals(136, bounds.menuHeight());
    assertEquals(120, bounds.viewportHeight());
    assertEquals(120, bounds.contentHeight());
  }

  @Test
  void computeCapsTallMenuAndAddsScrollbarWidth() {
    PulldownLayout.Bounds bounds = PulldownLayout.compute(120, 140, 400, 10, 12, 18, 200);
    assertTrue(bounds.scrollable());
    assertEquals(140, bounds.itemWidth());
    assertEquals(158, bounds.menuWidth());
    assertEquals(200, bounds.menuHeight());
    assertEquals(178, bounds.viewportHeight());
    assertEquals(400, bounds.contentHeight());
    assertEquals(222, PulldownLayout.maxOffset(bounds.contentHeight(), bounds.viewportHeight()));
  }

  @Test
  void computeHandlesZeroEmptyAndTinyViewportsWithoutErrors() {
    PulldownLayout.Bounds uncapped = PulldownLayout.compute(80, 60, 100, 8, 8, 16, 0);
    assertFalse(uncapped.scrollable());
    assertEquals(116, uncapped.menuHeight());

    PulldownLayout.Bounds empty = PulldownLayout.compute(80, 0, 0, 8, 8, 16, 100);
    assertFalse(empty.scrollable());
    assertEquals(16, empty.menuHeight());
    assertEquals(0, empty.viewportHeight());
    assertEquals(0, PulldownLayout.maxOffset(empty.contentHeight(), empty.viewportHeight()));

    PulldownLayout.Bounds tiny = PulldownLayout.compute(80, 60, 100, 10, 10, 16, 12);
    assertTrue(tiny.scrollable());
    assertEquals(12, tiny.menuHeight());
    assertEquals(0, tiny.viewportHeight());
    assertEquals(100, PulldownLayout.maxOffset(tiny.contentHeight(), tiny.viewportHeight()));
    assertEquals(1.0f, PulldownLayout.scrollBarRatio(tiny.contentHeight(), tiny.viewportHeight()));
  }

  @Test
  void clampOffsetAndEnsureRangeVisibleCoverAllScrollRegions() {
    assertEquals(0, PulldownLayout.clampOffset(-10, 300, 100));
    assertEquals(120, PulldownLayout.clampOffset(120, 300, 100));
    assertEquals(200, PulldownLayout.clampOffset(999, 300, 100));
    assertEquals(0, PulldownLayout.clampOffset(50, 80, 100));

    // Item already visible
    assertEquals(100, PulldownLayout.ensureRangeVisible(100, 120, 25, 300, 100));
    // Item above viewport
    assertEquals(40, PulldownLayout.ensureRangeVisible(100, 40, 25, 300, 100));
    // Item below viewport
    assertEquals(145, PulldownLayout.ensureRangeVisible(100, 220, 25, 300, 100));
    // Single item taller than viewport aligns top edge
    assertEquals(120, PulldownLayout.ensureRangeVisible(50, 120, 150, 300, 100));
    // Zero-height viewport leaves clamped offset unchanged
    assertEquals(50, PulldownLayout.ensureRangeVisible(50, 200, 25, 300, 0));
  }

  @Test
  void scrollBarMathHandlesNormalAndNonFiniteInputs() {
    assertEquals(0.25f, PulldownLayout.scrollBarRatio(400, 100), 0.0001f);
    assertEquals(1.0f, PulldownLayout.scrollBarRatio(50, 100), 0.0001f);
    assertEquals(1.0f, PulldownLayout.scrollBarRatio(0, 100), 0.0001f);

    assertEquals(0.0f, PulldownLayout.scrollBarOffset(0, 400, 100), 0.0001f);
    assertEquals(0.5f, PulldownLayout.scrollBarOffset(150, 400, 100), 0.0001f);
    assertEquals(1.0f, PulldownLayout.scrollBarOffset(999, 400, 100), 0.0001f);
    assertEquals(0.0f, PulldownLayout.scrollBarOffset(50, 80, 100), 0.0001f);

    assertEquals(0, PulldownLayout.offsetFromScrollBar(0.0f, 400, 100));
    assertEquals(150, PulldownLayout.offsetFromScrollBar(0.5f, 400, 100));
    assertEquals(300, PulldownLayout.offsetFromScrollBar(1.5f, 400, 100));
    assertEquals(0, PulldownLayout.offsetFromScrollBar(-0.5f, 400, 100));
    assertEquals(0, PulldownLayout.offsetFromScrollBar(Float.NaN, 400, 100));
    assertEquals(0, PulldownLayout.offsetFromScrollBar(Float.POSITIVE_INFINITY, 400, 100));
    assertEquals(0, PulldownLayout.offsetFromScrollBar(0.5f, 80, 100));
  }

  @Test
  void wheelDeltaRespectsDirectionAndSmallViewports() {
    assertEquals(0, PulldownLayout.wheelDelta(0, 20, 100));
    assertEquals(0, PulldownLayout.wheelDelta(1, 0, 100));
    assertEquals(-40, PulldownLayout.wheelDelta(1, 20, 100));
    assertEquals(40, PulldownLayout.wheelDelta(-1, 20, 100));
    // Viewport leaves only one step of scroll delta
    assertEquals(-20, PulldownLayout.wheelDelta(1, 20, 35));
    assertEquals(20, PulldownLayout.wheelDelta(-1, 20, 35));
  }

  @Test
  void positioningClampsSafelyIncludingOversizedMenus() {
    PulldownLayout.Position normal = PulldownLayout.positionForButton(100, 200, 24, 150, 120, 40, 20, 800, 600);
    assertEquals(100, normal.x());
    assertEquals(162, normal.y());

    PulldownLayout.Position clampedEdge = PulldownLayout.positionForButton(750, 590, 24, 150, 120, 0, 20, 800, 600);
    assertEquals(650, clampedEdge.x());
    assertEquals(480, clampedEdge.y());

    PulldownLayout.Position oversizedButton = PulldownLayout.positionForButton(100, 100, 24, 900, 700, 0, 20, 800, 600);
    assertEquals(0, oversizedButton.x());
    assertEquals(0, oversizedButton.y());

    PulldownLayout.Position contextNormal = PulldownLayout.positionForContextClick(200, 300, 120, 80, 800, 600);
    assertEquals(200, contextNormal.x());
    assertEquals(220, contextNormal.y());

    PulldownLayout.Position contextOversized = PulldownLayout.positionForContextClick(50, 50, 900, 700, 800, 600);
    assertEquals(0, contextOversized.x());
    assertEquals(0, contextOversized.y());
  }

  @Test
  void highlightFollowsActiveInputSource() {
    // Disabled items are never highlighted in either modality.
    assertFalse(
        PulldownLayout.isItemHighlighted(true, PulldownLayout.HighlightSource.POINTER, true, true, true, true, true));
    assertFalse(
        PulldownLayout.isItemHighlighted(true, PulldownLayout.HighlightSource.KEYBOARD, true, true, true, true, true));

    // Pointer mode: hover wins over active/chosen, then falls back to active, then chosen.
    assertTrue(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.POINTER, true, true, true, false, false));
    assertFalse(
        PulldownLayout.isItemHighlighted(false, PulldownLayout.HighlightSource.POINTER, true, false, true, true, true));
    assertTrue(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.POINTER, false, false, true, true, false));
    assertTrue(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.POINTER, false, false, false, false, true));

    // Keyboard mode: active wins even while another item is hovered, falling back to chosen if inactive.
    assertFalse(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.KEYBOARD, true, true, true, false, false));
    assertTrue(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.KEYBOARD, true, false, true, true, false));
    assertTrue(
        PulldownLayout.isItemHighlighted(
            false, PulldownLayout.HighlightSource.KEYBOARD, true, false, false, false, true));
  }
}
