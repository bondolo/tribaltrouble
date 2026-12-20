package com.oddlabs.tt.window;

import java.util.Comparator;

/// A monitor display mode (resolution, bit depth, refresh rate)
public final class DisplayMode implements Comparable<DisplayMode> {

  public static final int MIN_WIDTH = 1024;
  public static final int MIN_HEIGHT = 720;
  public static final int MIN_PIXELS = MIN_WIDTH * MIN_HEIGHT;

  public static final int MIN_FREQ = 24; // may also be zero for "unknown"
  public static final int MIN_BPP = 8;

  public static final DisplayMode[] WINDOWED_PRESETS =
      new DisplayMode[] {
        new DisplayMode(3840, 2160, 32, 60),
        new DisplayMode(2560, 1440, 32, 60),
        new DisplayMode(1920, 1080, 32, 60),
        new DisplayMode(1680, 1050, 32, 60),
        new DisplayMode(1600, 900, 32, 60),
        new DisplayMode(1440, 900, 32, 60),
        new DisplayMode(1366, 768, 32, 60),
        new DisplayMode(1280, 800, 32, 60),
        new DisplayMode(1280, 720, 32, 60),
        new DisplayMode(1024, 768, 32, 60),
      };

  private static final DisplayMode DEFAULT_MODE = new DisplayMode(0, 0, 0, 0);

  private static final Comparator<DisplayMode> COMPARATOR =
      Comparator.comparingInt(DisplayMode::getDistanceFromBestMode)
          .thenComparingInt(m -> m.getBitsPerPixel() - DEFAULT_MODE.getBitsPerPixel())
          .thenComparingInt(m -> m.getFrequency() - DEFAULT_MODE.getFrequency());

  private final int width;
  private final int height;
  private final int freq;
  private final int bpp;

  public DisplayMode(int width, int height, int bpp, int freq) {
    this.width = width;
    this.height = height;
    this.bpp = bpp;
    this.freq = freq;
  }

  // Elias: sort after largest bpp first, then lowest freq to accommodate broken monitors lying about their
  // capabilities
  @Override
  public int compareTo(DisplayMode o) {
    return COMPARATOR.compare(this, o);
  }

  private static int getDistanceFromBestMode(DisplayMode mode) {
    int dx = Math.abs(DEFAULT_MODE.getWidth() - mode.getWidth());
    int dy = Math.abs(DEFAULT_MODE.getHeight() - mode.getHeight());
    return dx + dy;
  }

  /// Returns whether a display mode meets minimum resolution, pixel count, bit depth, and refresh rate requirements.
  public static boolean isModeValid(DisplayMode mode) {
    return (mode.getWidth() >= MIN_WIDTH || mode.getHeight() >= MIN_HEIGHT)
        && (mode.getWidth() * mode.getHeight()) >= MIN_PIXELS
        && mode.getBitsPerPixel() >= MIN_BPP
        && (mode.getFrequency() == 0 || mode.getFrequency() >= MIN_FREQ);
  }

  @Override
  public String toString() {
    return width + "x" + height + " " + bpp + "bit " + freq + "Hz";
  }

  public int getWidth() {
    return width;
  }

  public int getHeight() {
    return height;
  }

  public int getFrequency() {
    return freq;
  }

  public int getBitsPerPixel() {
    return bpp;
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof DisplayMode other_mode
        && isEquivalent(other_mode)
        && getFrequency() == other_mode.getFrequency()
        && getBitsPerPixel() == other_mode.getBitsPerPixel();
  }

  public boolean isEquivalent(DisplayMode other_mode) {
    return getWidth() == other_mode.getWidth() && getHeight() == other_mode.getHeight();
  }

  @Override
  public int hashCode() {
    return width ^ height ^ freq ^ bpp;
  }
}
