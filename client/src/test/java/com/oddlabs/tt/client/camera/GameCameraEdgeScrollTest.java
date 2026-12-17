package com.oddlabs.tt.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Tests inner scroll buffers, outer overshoot halo, and coast-out decay on {@link EdgeScrollController}.
@NullMarked
final class GameCameraEdgeScrollTest {
  private static final int VIEW_WIDTH = 800;
  private static final int VIEW_HEIGHT = 600;
  private static final int LOGICAL_WIDTH = 800;
  private static final int LOGICAL_HEIGHT = 600;
  private static final float EPSILON = 1e-5f;

  @Test
  void testFullscreenVsWindowedInnerScrollBufferThresholds() {
    var controller = new EdgeScrollController();

    assertFalse(
        controller.update(
            true, true, true, false, 10, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertFalse(controller.isActive());

    assertTrue(
        controller.update(
            true, true, true, false, 4, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertTrue(controller.isActive());

    controller.reset();

    assertTrue(
        controller.update(
            true, true, false, false, 10, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertTrue(controller.isActive());

    assertFalse(
        controller.update(
            true, true, false, false, 16, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertFalse(controller.isActive());
    assertFalse(controller.isCoasting());
  }

  @Test
  void testOuterOvershootHaloContinuesScrollingInLeftRightBottomAndCorner() {
    var controller = new EdgeScrollController();

    // Continuing from inner edge scroll into right outer halo must not re-trigger started.
    assertTrue(
        controller.update(
            true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            795,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            820f,
            300f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertTrue(controller.isActive());
    assertTrue(controller.getScrollX() > 0f);
    assertEquals(1f, Math.hypot(controller.getScrollX(), controller.getScrollY()), EPSILON);

    // Fast flick from interior directly into left outer halo starts scrolling.
    assertFalse(
        controller.update(
            true, true, false, false, 400, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertTrue(
        controller.update(
            true,
            false,
            false,
            false,
            400,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            -20f,
            300f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertTrue(controller.isActive());
    assertTrue(controller.getScrollX() < 0f);
    assertEquals(1f, Math.hypot(controller.getScrollX(), controller.getScrollY()), EPSILON);

    // Bottom edge halo produces negative camera Y (bottom in bottom-left camera coords).
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            400,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            400f,
            620f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertTrue(controller.isActive());
    assertTrue(controller.getScrollY() < 0f);

    // Bottom-right corner halo produces diagonal unit vector.
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            400,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            830f,
            630f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertTrue(controller.isActive());
    assertTrue(controller.getScrollX() > 0f);
    assertTrue(controller.getScrollY() < 0f);
    assertEquals(1f, Math.hypot(controller.getScrollX(), controller.getScrollY()), EPSILON);
  }

  @Test
  void testTitleBarAndOverlappingWindowAreExcludedFromOuterHalo() {
    var controller = new EdgeScrollController();

    // Enter window and start scrolling near top edge, then move up into title bar (relY < 0).
    assertTrue(
        controller.update(
            true, true, false, false, 400, 595, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            400,
            595,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            400f,
            -10f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertFalse(controller.isActive());
    assertTrue(controller.isCoasting());

    // Moving onto an overlapping interior window (!mouseFocused, inside logical rect) does not engage halo.
    controller.reset();
    assertFalse(
        controller.update(
            true, true, false, false, 400, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            400,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            400f,
            300f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertFalse(controller.isActive());
    assertFalse(controller.isCoasting());
  }

  @Test
  void testExitingHaloDisarmsUntilPointerReEntersWindow() {
    var controller = new EdgeScrollController();

    assertTrue(
        controller.update(
            true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));

    // Move beyond OUTER_HALO_PX (800 + 64 = 864): disarms halo and begins coasting.
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            795,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            LOGICAL_WIDTH + EdgeScrollController.OUTER_HALO_PX,
            300f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertFalse(controller.isActive());
    assertTrue(controller.isCoasting());

    // Moving back into the 64 px band from outside must NOT re-trigger scrolling.
    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            795,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            true,
            820f,
            300f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertFalse(controller.isActive());

    // Re-entering the window re-arms edge scrolling.
    assertTrue(
        controller.update(
            true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    assertTrue(controller.isActive());
  }

  @Test
  void testCoastDecayWaylandFallbackAndImmediateStopConditions() {
    var controller = new EdgeScrollController();

    // Start scrolling near right edge, then lose mouse focus without global mouse (Wayland fallback).
    assertTrue(
        controller.update(
            true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT));
    float initialScrollX = controller.getScrollX();
    assertTrue(initialScrollX > 0f);

    assertFalse(
        controller.update(
            true,
            false,
            false,
            false,
            795,
            300,
            VIEW_WIDTH,
            VIEW_HEIGHT,
            false,
            0f,
            0f,
            LOGICAL_WIDTH,
            LOGICAL_HEIGHT));
    assertFalse(controller.isActive());
    assertTrue(controller.isCoasting());

    controller.advanceCoast(EdgeScrollController.COAST_DECAY_SECONDS / 2f);
    assertTrue(controller.isCoasting());
    assertEquals(initialScrollX * 0.5f, controller.getScrollX(), EPSILON);

    controller.advanceCoast(EdgeScrollController.COAST_DECAY_SECONDS / 2f);
    assertFalse(controller.isCoasting());
    assertEquals(0f, controller.getScrollX(), EPSILON);
    assertEquals(0f, controller.getScrollY(), EPSILON);

    // Cancel coast stops immediately.
    controller.update(
        true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    controller.update(
        true, false, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    assertTrue(controller.isCoasting());
    controller.cancelCoast();
    assertFalse(controller.isCoasting());
    assertEquals(0f, controller.getScrollX(), EPSILON);

    // Re-entering interior, losing window focus, or starting selection stops without coasting.
    controller.update(
        true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    controller.update(
        true, false, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    assertTrue(controller.isCoasting());
    controller.update(
        true, true, false, false, 400, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    assertFalse(controller.isCoasting());
    assertEquals(0f, controller.getScrollX(), EPSILON);

    controller.update(
        true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    controller.update(
        false, false, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    assertFalse(controller.isActive());
    assertFalse(controller.isCoasting());
    assertEquals(0f, controller.getScrollX(), EPSILON);

    controller.update(
        true, true, false, false, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    controller.update(
        true, true, false, true, 795, 300, VIEW_WIDTH, VIEW_HEIGHT, false, 0f, 0f, LOGICAL_WIDTH, LOGICAL_HEIGHT);
    assertFalse(controller.isActive());
    assertFalse(controller.isCoasting());
    assertEquals(0f, controller.getScrollX(), EPSILON);
  }
}
