package com.oddlabs.imageutil;

import java.awt.image.BufferedImage;

/// Edge-preserving guided filter that transfers high-resolution team-decal detail from an authoritative original mask
/// onto the regions and tint intensity of a lower-resolution 2005 legacy mask.
final class GuidedTeamDecalFilter {
  static final double DEFAULT_EPS = 0.001;
  private static final int HIGH_SCALE_RATIO = 4;
  private static final int RADIUS_HIGH_SCALE = 5;
  private static final int RADIUS_LOW_SCALE = 3;
  private static final double LEGACY_ZERO_THRESHOLD = 0.015;
  private static final double OUTPUT_ZERO_THRESHOLD = 0.03;
  private static final double GUIDE_ZERO_THRESHOLD = 0.01;
  private static final double LEGACY_SUPPRESS_THRESHOLD = 0.25;

  private GuidedTeamDecalFilter() {}

  /// Returns the default guided-filter window radius for the given guide-to-legacy width ratio.
  static int defaultRadius(int guideWidth, int legacyWidth) {
    if (guideWidth <= 0 || legacyWidth <= 0) {
      throw new IllegalArgumentException(
          "Widths must be positive, got guideWidth=" + guideWidth + ", legacyWidth=" + legacyWidth);
    }
    int scaleRatio = guideWidth / legacyWidth;
    return scaleRatio >= HIGH_SCALE_RATIO ? RADIUS_HIGH_SCALE : RADIUS_LOW_SCALE;
  }

  /// Applies the guided filter using default radius and epsilon derived from the guide-to-legacy resolution ratio.
  static BufferedImage filter(BufferedImage guide, BufferedImage legacy) {
    return filter(guide, legacy, defaultRadius(guide.getWidth(), legacy.getWidth()), DEFAULT_EPS);
  }

  /// Applies an edge-preserving guided filter returning an 8-bit grayscale mask matching `guide`'s dimensions.
  static BufferedImage filter(BufferedImage guide, BufferedImage legacy, int radius, double eps) {
    if (radius < 1) {
      throw new IllegalArgumentException("Filter radius must be >= 1, got: " + radius);
    }
    if (eps <= 0.0 || !Double.isFinite(eps)) {
      throw new IllegalArgumentException("Filter eps must be finite and > 0, got: " + eps);
    }

    int w = guide.getWidth();
    int h = guide.getHeight();
    double[] guidePlane = GrayscaleSamples.readNormalizedDoublePlane(guide);

    double[] legacyPlane = upscaleBicubic(legacy, w, h);
    double[] filtered = guidedFilter(guidePlane, legacyPlane, w, h, radius, eps);

    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int i = y * w + x;
        int qByte = (int) Math.clamp(Math.round(filtered[i] * 255.0), 0, 255);
        out.getRaster().setSample(x, y, 0, qByte);
      }
    }
    return out;
  }

  private static double catmullWeight(double d) {
    double a = Math.abs(d);
    if (a <= 1.0) {
      return 1.5 * a * a * a - 2.5 * a * a + 1.0;
    }
    if (a < 2.0) {
      return -0.5 * a * a * a + 2.5 * a * a - 4.0 * a + 2.0;
    }
    return 0.0;
  }

  private static double[] upscaleBicubic(BufferedImage src, int dstW, int dstH) {
    int sw = src.getWidth();
    int sh = src.getHeight();
    double[] out = new double[dstW * dstH];
    double[] s = GrayscaleSamples.readNormalizedDoublePlane(src);
    for (int y = 0; y < dstH; y++) {
      double fy = (y + 0.5) * sh / dstH - 0.5;
      int iy = (int) Math.floor(fy);
      double ty = fy - iy;
      for (int x = 0; x < dstW; x++) {
        double fx = (x + 0.5) * sw / dstW - 0.5;
        int ix = (int) Math.floor(fx);
        double tx = fx - ix;
        double val = 0.0;
        for (int dy = -1; dy <= 2; dy++) {
          int sy = Math.clamp(iy + dy, 0, sh - 1);
          double wy = catmullWeight(dy - ty);
          double row = 0.0;
          for (int dx = -1; dx <= 2; dx++) {
            int sx = Math.clamp(ix + dx, 0, sw - 1);
            row += s[sy * sw + sx] * catmullWeight(dx - tx);
          }
          val += row * wy;
        }
        out[y * dstW + x] = Math.clamp(val, 0.0, 1.0);
      }
    }
    return out;
  }

  private static double[] boxFilter(double[] src, int w, int h, int r) {
    double[] tmp = new double[w * h];
    double[] dst = new double[w * h];
    double inv = 1.0 / (2 * r + 1);
    for (int y = 0; y < h; y++) {
      int row = y * w;
      double sum = 0.0;
      for (int x = -r; x <= r; x++) {
        sum += src[row + Math.clamp(x, 0, w - 1)];
      }
      for (int x = 0; x < w; x++) {
        tmp[row + x] = sum * inv;
        int addX = Math.min(w - 1, x + r + 1);
        int subX = Math.max(0, x - r);
        sum += src[row + addX] - src[row + subX];
      }
    }
    for (int x = 0; x < w; x++) {
      double sum = 0.0;
      for (int y = -r; y <= r; y++) {
        sum += tmp[Math.clamp(y, 0, h - 1) * w + x];
      }
      for (int y = 0; y < h; y++) {
        dst[y * w + x] = sum * inv;
        int addY = Math.min(h - 1, y + r + 1);
        int subY = Math.max(0, y - r);
        sum += tmp[addY * w + x] - tmp[subY * w + x];
      }
    }
    return dst;
  }

  private static double[] guidedFilter(double[] guide, double[] input, int w, int h, int r, double eps) {
    int n = w * h;
    double[] meanI = boxFilter(guide, w, h, r);
    double[] meanP = boxFilter(input, w, h, r);
    double[] guideSq = new double[n];
    double[] guideInput = new double[n];
    for (int i = 0; i < n; i++) {
      guideSq[i] = guide[i] * guide[i];
      guideInput[i] = guide[i] * input[i];
    }
    double[] meanII = boxFilter(guideSq, w, h, r);
    double[] meanIp = boxFilter(guideInput, w, h, r);

    double[] a = new double[n];
    double[] b = new double[n];
    for (int i = 0; i < n; i++) {
      double varI = Math.max(0.0, meanII[i] - meanI[i] * meanI[i]);
      double covIp = meanIp[i] - meanI[i] * meanP[i];
      double ai = Math.max(0.0, covIp / (varI + eps));
      a[i] = ai;
      b[i] = meanP[i] - ai * meanI[i];
    }

    double[] meanA = boxFilter(a, w, h, r);
    double[] meanB = boxFilter(b, w, h, r);
    double[] q = new double[n];
    for (int i = 0; i < n; i++) {
      double v = meanA[i] * guide[i] + meanB[i];
      if (input[i] < LEGACY_ZERO_THRESHOLD && v < OUTPUT_ZERO_THRESHOLD) {
        v = 0.0;
      }
      if (guide[i] < GUIDE_ZERO_THRESHOLD && input[i] < LEGACY_SUPPRESS_THRESHOLD) {
        v = 0.0;
      }
      q[i] = Math.clamp(v, 0.0, 1.0);
    }
    return q;
  }
}
