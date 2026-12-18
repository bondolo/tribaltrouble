package com.oddlabs.tt.client.render;

/// Deterministic SplitMix64 hashing utilities for client-side visual variation.
final class VisualHash {
  private VisualHash() {}

  static long packFloats(float x, float y) {
    return (((long) Float.floatToIntBits(x)) << 32) | (Float.floatToIntBits(y) & 0xFFFF_FFFFL);
  }

  static long packInts(int x, int y) {
    return (((long) x) << 32) | (y & 0xFFFF_FFFFL);
  }

  static long saltType(long seed, long saltIndex) {
    return seed ^ (saltIndex * 0xD2B7_4407_B1CE_6E93L);
  }

  static long mix64(long state) {
    long z = state + 0x9E37_79B9_7F4A_7C15L;
    z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
    z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
    return z ^ (z >>> 31);
  }

  static float unitFloat(long mixed) {
    return ((mixed >>> 40) & 0xFF_FFFFL) / (float) (1 << 24);
  }
}
