package com.oddlabs.tt.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/// Tests display mode filtering, deduplication by resolution, and refresh rate selection.
final class LWJGL3WindowDisplayModeTest {

  @Test
  void testPrefersHighestRefreshRate() {
    var mode60 = new DisplayMode(1920, 1080, 32, 60);
    var mode120 = new DisplayMode(1920, 1080, 32, 120);
    var mode144 = new DisplayMode(1920, 1080, 32, 144);

    List<DisplayMode> result = LWJGL3Window.filterAndSortModes(List.of(mode120, mode60, mode144));
    assertEquals(1, result.size());
    assertEquals(144, result.getFirst().getFrequency());
  }

  @Test
  void testPrefersHigherBitDepthWhenFrequencyMatches() {
    var mode16 = new DisplayMode(1280, 720, 16, 60);
    var mode32 = new DisplayMode(1280, 720, 32, 60);

    List<DisplayMode> result = LWJGL3Window.filterAndSortModes(List.of(mode16, mode32));
    assertEquals(1, result.size());
    assertEquals(32, result.getFirst().getBitsPerPixel());
  }

  @Test
  void testSortOrderWidthThenHeightDescending() {
    var mode4k = new DisplayMode(3840, 2160, 32, 60);
    var mode1080p = new DisplayMode(1920, 1080, 32, 60);
    var mode1440p = new DisplayMode(2560, 1440, 32, 60);
    var modeUltraWide = new DisplayMode(2560, 1080, 32, 60);

    List<DisplayMode> result =
        LWJGL3Window.filterAndSortModes(List.of(mode1080p, mode4k, modeUltraWide, mode1440p));

    assertEquals(4, result.size());
    assertEquals(3840, result.get(0).getWidth());
    assertEquals(2560, result.get(1).getWidth());
    assertEquals(1440, result.get(1).getHeight());
    assertEquals(2560, result.get(2).getWidth());
    assertEquals(1080, result.get(2).getHeight());
    assertEquals(1920, result.get(3).getWidth());
  }

  @Test
  void testMacNativeModesDoNotExceedNativeDimensions() {
    if (!System.getProperty("os.name").toLowerCase().contains("mac")) return;
    List<DisplayMode> modes = LWJGL3Window.getMacNativeDisplayModes();
    if (modes == null || modes.isEmpty()) return;

    // Modes returned by getMacNativeDisplayModes are not yet filtered by filterAndSortModes
    // Ensure that filterAndSortModes also works cleanly on them
    List<DisplayMode> filtered = LWJGL3Window.filterAndSortModes(modes);
    assertFalse(filtered.isEmpty());
    // Max mode is the first in filtered list
    DisplayMode maxMode = filtered.getFirst();
    for (DisplayMode mode : filtered) {
      assertTrue(mode.getWidth() <= maxMode.getWidth());
      assertTrue(mode.getHeight() <= maxMode.getHeight());
      assertTrue(mode.getFrequency() > 0);
    }
  }

  @Test
  void testWindowedDisplayModesWithinLimits() {
    LWJGL3Window window;
    try {
      window = new LWJGL3Window();
    } catch (IllegalStateException e) {
      // Headless test environment without SDL video display
      return;
    }
    List<DisplayMode> windowedModes = window.getWindowedDisplayModes();
    assertFalse(windowedModes.isEmpty());
    for (DisplayMode mode : windowedModes) {
      assertTrue(mode.getWidth() >= DisplayMode.MIN_WIDTH);
      assertTrue(mode.getHeight() >= DisplayMode.MIN_HEIGHT);
      assertTrue(List.of(DisplayMode.WINDOWED_PRESETS).contains(mode));
    }
  }
}
