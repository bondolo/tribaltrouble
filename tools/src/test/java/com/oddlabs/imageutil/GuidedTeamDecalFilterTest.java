package com.oddlabs.imageutil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link GuidedTeamDecalFilter}.
@NullMarked
final class GuidedTeamDecalFilterTest {
  private static void fillGray(BufferedImage img, int x0, int y0, int x1, int y1, int value) {
    var raster = img.getRaster();
    for (int y = y0; y < y1; y++) {
      for (int x = x0; x < x1; x++) {
        raster.setSample(x, y, 0, value);
      }
    }
  }

  private static int sampleGray(BufferedImage img, int x, int y) {
    return img.getRaster().getSample(x, y, 0);
  }

  @Test
  void suppressesExtraGuideRegionsWhereLegacyIsBlack() {
    BufferedImage guide = new BufferedImage(64, 64, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(guide, 4, 16, 24, 48, 255);
    fillGray(guide, 40, 16, 60, 48, 255);

    BufferedImage legacy = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(legacy, 1, 4, 6, 12, 220);

    BufferedImage out = GuidedTeamDecalFilter.filter(guide, legacy);
    assertEquals(64, out.getWidth());
    assertEquals(64, out.getHeight());
    assertEquals(BufferedImage.TYPE_BYTE_GRAY, out.getType());

    int leftCenter = sampleGray(out, 14, 32);
    int rightCenter = sampleGray(out, 50, 32);
    assertTrue(leftCenter > 180, "Expected left active region to remain bright, got " + leftCenter);
    assertEquals(0, rightCenter, "Expected guide-only right region to be suppressed to 0");
  }

  @Test
  void transfersHighResGuideEdgeAndPreservesLegacyIntensity() {
    BufferedImage guide = new BufferedImage(64, 64, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(guide, 0, 0, 32, 64, 255);

    BufferedImage legacy = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(legacy, 0, 0, 8, 16, 128);

    BufferedImage out = GuidedTeamDecalFilter.filter(guide, legacy);

    double sum = 0.0;
    int count = 0;
    for (int y = 8; y < 56; y++) {
      for (int x = 4; x < 28; x++) {
        sum += sampleGray(out, x, y);
        count++;
      }
    }
    double meanActive = sum / count;
    assertTrue(Math.abs(meanActive - 128.0) < 8.0, "Expected active mean tint close to legacy 128, got " + meanActive);

    int insideEdge = sampleGray(out, 31, 32);
    int outsideEdge = sampleGray(out, 32, 32);
    assertTrue(insideEdge > 100, "Expected crisp active edge at x=31, got " + insideEdge);
    assertTrue(outsideEdge < 10, "Expected suppressed edge at x=32, got " + outsideEdge);
  }

  @Test
  void defaultRadiusAndParameterValidation() {
    assertEquals(5, GuidedTeamDecalFilter.defaultRadius(1024, 256));
    assertEquals(3, GuidedTeamDecalFilter.defaultRadius(1024, 512));
    assertEquals(3, GuidedTeamDecalFilter.defaultRadius(1024, 1024));

    assertThrows(IllegalArgumentException.class, () -> GuidedTeamDecalFilter.defaultRadius(0, 256));
    assertThrows(IllegalArgumentException.class, () -> GuidedTeamDecalFilter.defaultRadius(1024, 0));

    BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_BYTE_GRAY);
    assertThrows(IllegalArgumentException.class, () -> GuidedTeamDecalFilter.filter(img, img, 0, 0.001));
    assertThrows(IllegalArgumentException.class, () -> GuidedTeamDecalFilter.filter(img, img, 3, 0.0));
    assertThrows(IllegalArgumentException.class, () -> GuidedTeamDecalFilter.filter(img, img, 3, Double.NaN));
  }

  @Test
  void byteGrayGuideAndLegacyAreNotGammaLifted() {
    BufferedImage guide = new BufferedImage(32, 32, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(guide, 4, 4, 28, 28, 255);

    BufferedImage legacy = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
    fillGray(legacy, 2, 2, 14, 14, 64);

    BufferedImage out = GuidedTeamDecalFilter.filter(guide, legacy);
    double sum = 0.0;
    int count = 0;
    for (int y = 8; y < 24; y++) {
      for (int x = 8; x < 24; x++) {
        sum += sampleGray(out, x, y);
        count++;
      }
    }
    double mean = sum / count;
    assertTrue(Math.abs(mean - 64.0) < 4.0, "Expected raw TYPE_BYTE_GRAY mean ~64, not gamma-lifted (~137): " + mean);
  }
}
