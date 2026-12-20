package com.oddlabs.tt.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
final class DisplayModeTest {

  @Test
  void testDimensionsAndProperties() {
    DisplayMode mode = new DisplayMode(1920, 1080, 32, 60);
    assertEquals(1920, mode.getWidth());
    assertEquals(1080, mode.getHeight());
    assertEquals(32, mode.getBitsPerPixel());
    assertEquals(60, mode.getFrequency());
    assertTrue(DisplayMode.isModeValid(mode));
    assertNotNull(mode.toString());
  }

  @Test
  void testValidity() {
    DisplayMode valid = new DisplayMode(1024, 768, 32, 60);
    assertTrue(DisplayMode.isModeValid(valid));

    DisplayMode invalid = new DisplayMode(320, 240, 32, 60);
    assertFalse(DisplayMode.isModeValid(invalid));
  }

  @Test
  void testEquivalenceAndComparison() {
    DisplayMode mode1 = new DisplayMode(1280, 720, 32, 60);
    DisplayMode mode2 = new DisplayMode(1920, 1080, 32, 60);
    DisplayMode mode3 = new DisplayMode(1280, 720, 32, 60);
    DisplayMode mode4 = new DisplayMode(1280, 720, 16, 60);

    assertTrue(mode1.isEquivalent(mode3));
    assertTrue(mode1.isEquivalent(mode4));
    assertEquals(mode1, mode3);
    assertEquals(mode1.hashCode(), mode3.hashCode());
    assertNotNull(mode1.compareTo(mode2));
  }
}
