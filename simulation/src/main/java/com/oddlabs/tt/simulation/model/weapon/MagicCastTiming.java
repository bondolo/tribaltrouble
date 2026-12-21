package com.oddlabs.tt.simulation.model.weapon;

/// Validated cast offset, animation duration, and frame ratio timings for a magic spell.
public record MagicCastTiming(
    float offsetX, float offsetY, float offsetZ, float secondsPerAnim, float initRatio, float releaseRatio) {
  public MagicCastTiming {
    if (!Float.isFinite(offsetX) || !Float.isFinite(offsetY) || !Float.isFinite(offsetZ)) {
      throw new IllegalArgumentException(
          "offsets must be finite, got [" + offsetX + ", " + offsetY + ", " + offsetZ + "]");
    }
    if (!Float.isFinite(secondsPerAnim) || secondsPerAnim <= 0f) {
      throw new IllegalArgumentException("secondsPerAnim must be finite and > 0, got " + secondsPerAnim);
    }
    if (!Float.isFinite(initRatio) || initRatio < 0f || initRatio > 1f) {
      throw new IllegalArgumentException("initRatio must be finite and in [0, 1], got " + initRatio);
    }
    if (!Float.isFinite(releaseRatio) || releaseRatio < 0f || releaseRatio > 1f) {
      throw new IllegalArgumentException("releaseRatio must be finite and in [0, 1], got " + releaseRatio);
    }
    if (initRatio > releaseRatio) {
      throw new IllegalArgumentException(
          "initRatio (" + initRatio + ") must be <= releaseRatio (" + releaseRatio + ")");
    }
  }

  public float secondsPerInit() {
    return initRatio * secondsPerAnim;
  }

  public float secondsPerRelease() {
    return releaseRatio * secondsPerAnim;
  }
}
