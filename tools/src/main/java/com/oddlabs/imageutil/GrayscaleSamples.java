package com.oddlabs.imageutil;

import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;

/// Reads raw grayscale raster samples without triggering Java's `CS_GRAY -> sRGB` `getRGB()` gamma lift.
public final class GrayscaleSamples {
  private static final float INV_BYTE_F = 1.0f / 255.0f;
  private static final float INV_USHORT_F = 1.0f / 65535.0f;
  private static final double INV_BYTE_D = 1.0 / 255.0;
  private static final double INV_USHORT_D = 1.0 / 65535.0;

  private GrayscaleSamples() {}

  /// Returns `true` for 8-bit or 16-bit grayscale raster formats whose `getRGB()` applies a gamma lift.
  public static boolean isRawGrayscale(BufferedImage image) {
    int type = image.getType();
    return type == BufferedImage.TYPE_BYTE_GRAY || type == BufferedImage.TYPE_USHORT_GRAY;
  }

  /// Reads a single normalized `[0..1]` float plane using raw samples for grayscale formats and red channel otherwise.
  public static float[] readNormalizedFloatPlane(BufferedImage image) {
    int w = image.getWidth();
    int h = image.getHeight();
    float[] out = new float[w * h];
    int type = image.getType();
    if (type == BufferedImage.TYPE_BYTE_GRAY) {
      WritableRaster raster = image.getRaster();
      for (int y = 0; y < h; y++) {
        int row = y * w;
        for (int x = 0; x < w; x++) {
          out[row + x] = (raster.getSample(x, y, 0) & 0xFF) * INV_BYTE_F;
        }
      }
      return out;
    }
    if (type == BufferedImage.TYPE_USHORT_GRAY) {
      WritableRaster raster = image.getRaster();
      for (int y = 0; y < h; y++) {
        int row = y * w;
        for (int x = 0; x < w; x++) {
          out[row + x] = (raster.getSample(x, y, 0) & 0xFFFF) * INV_USHORT_F;
        }
      }
      return out;
    }
    int[] rgb = image.getRGB(0, 0, w, h, null, 0, w);
    for (int i = 0; i < out.length; i++) {
      out[i] = ((rgb[i] >>> 16) & 0xFF) * INV_BYTE_F;
    }
    return out;
  }

  /// Reads a single normalized `[0..1]` double plane using raw samples for grayscale formats and blue channel
  /// otherwise.
  public static double[] readNormalizedDoublePlane(BufferedImage image) {
    int w = image.getWidth();
    int h = image.getHeight();
    double[] out = new double[w * h];
    int type = image.getType();
    if (type == BufferedImage.TYPE_BYTE_GRAY) {
      WritableRaster raster = image.getRaster();
      for (int y = 0; y < h; y++) {
        int row = y * w;
        for (int x = 0; x < w; x++) {
          out[row + x] = (raster.getSample(x, y, 0) & 0xFF) * INV_BYTE_D;
        }
      }
      return out;
    }
    if (type == BufferedImage.TYPE_USHORT_GRAY) {
      WritableRaster raster = image.getRaster();
      for (int y = 0; y < h; y++) {
        int row = y * w;
        for (int x = 0; x < w; x++) {
          out[row + x] = (raster.getSample(x, y, 0) & 0xFFFF) * INV_USHORT_D;
        }
      }
      return out;
    }
    for (int y = 0; y < h; y++) {
      int row = y * w;
      for (int x = 0; x < w; x++) {
        out[row + x] = (image.getRGB(x, y) & 0xFF) * INV_BYTE_D;
      }
    }
    return out;
  }

  /// Packs a `TYPE_BYTE_GRAY` or `TYPE_USHORT_GRAY` image into opaque RGBA bytes without gamma conversion.
  public static byte[] readRawGrayscaleRgbaBytes(BufferedImage image) {
    int w = image.getWidth();
    int h = image.getHeight();
    int type = image.getType();
    if (type != BufferedImage.TYPE_BYTE_GRAY && type != BufferedImage.TYPE_USHORT_GRAY) {
      throw new IllegalArgumentException("Expected TYPE_BYTE_GRAY or TYPE_USHORT_GRAY image, got type " + type);
    }
    WritableRaster raster = image.getRaster();
    byte[] bytes = new byte[w * h * 4];
    int index = 0;
    boolean isShort = type == BufferedImage.TYPE_USHORT_GRAY;
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int sample = raster.getSample(x, y, 0);
        byte v = (byte) (isShort ? ((sample & 0xFFFF) >>> 8) : (sample & 0xFF));
        bytes[index++] = v;
        bytes[index++] = v;
        bytes[index++] = v;
        bytes[index++] = (byte) 0xFF;
      }
    }
    return bytes;
  }
}
