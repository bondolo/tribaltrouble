package com.oddlabs.tt.engine.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.engine.image.GLImage;
import com.oddlabs.tt.engine.image.GLIntImage;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/// Verifies level calculation and layer mipmap normalization in {@link TextureArray}.
@NullMarked
final class TextureArrayTest {

  @Test
  void computeLevelCountMatchesFilterAndDimensions() {
    assertEquals(1, TextureArray.computeLevelCount(256, 1, GL11.GL_LINEAR));
    assertEquals(1, TextureArray.computeLevelCount(128, 128, GL11.GL_NEAREST));
    assertEquals(1, TextureArray.computeLevelCount(1, 1, GL11.GL_LINEAR));

    assertEquals(9, TextureArray.computeLevelCount(256, 1, GL11.GL_LINEAR_MIPMAP_LINEAR));
    assertEquals(8, TextureArray.computeLevelCount(128, 128, GL11.GL_NEAREST_MIPMAP_LINEAR));
    assertEquals(5, TextureArray.computeLevelCount(16, 16, GL11.GL_LINEAR_MIPMAP_NEAREST));
    assertEquals(1, TextureArray.computeLevelCount(1, 1, GL11.GL_NEAREST_MIPMAP_NEAREST));

    assertThrows(IllegalArgumentException.class, () -> TextureArray.computeLevelCount(0, 16, GL11.GL_LINEAR));
    assertThrows(IllegalArgumentException.class, () -> TextureArray.computeLevelCount(16, -1, GL11.GL_LINEAR));
  }

  @Test
  void normalizeLayerMipmapsRegeneratesSingleElementLutMipChain() {
    GLIntImage base = new GLIntImage(256, 1, GL11.GL_RGBA);
    GLImage[] mipmapped = TextureArray.normalizeLayerMipmaps(new GLImage[] {base}, 256, 1, 9);
    assertEquals(9, mipmapped.length);
    for (int level = 0; level < 9; level++) {
      assertEquals(Math.max(1, 256 >> level), mipmapped[level].getWidth());
      assertEquals(1, mipmapped[level].getHeight());
    }

    GLImage[] singleLevel = TextureArray.normalizeLayerMipmaps(new GLImage[] {base}, 256, 1, 1);
    assertEquals(1, singleLevel.length);
    assertSame(base, singleLevel[0]);
  }

  @Test
  void normalizeLayerMipmapsScalesAndBuildsExpectedLevels() {
    GLIntImage small = new GLIntImage(16, 16, GL11.GL_RGBA);

    GLImage[] scaledMipmapped = TextureArray.normalizeLayerMipmaps(new GLImage[] {small}, 128, 128, 8);
    assertEquals(8, scaledMipmapped.length);
    for (int level = 0; level < 8; level++) {
      assertEquals(128 >> level, scaledMipmapped[level].getWidth());
      assertEquals(128 >> level, scaledMipmapped[level].getHeight());
    }

    GLImage[] scaledSingle = TextureArray.normalizeLayerMipmaps(new GLImage[] {small}, 128, 128, 1);
    assertEquals(1, scaledSingle.length);
    assertEquals(128, scaledSingle[0].getWidth());
    assertEquals(128, scaledSingle[0].getHeight());
  }

  @Test
  void normalizeLayerMipmapsReusesCompleteChainAndRebuildsMismatchedLevels() {
    GLImage[] complete = new GLIntImage(128, 128, GL11.GL_RGBA).createMipMaps();
    GLImage[] reused = TextureArray.normalizeLayerMipmaps(complete, 128, 128, 8);
    assertSame(complete, reused);

    GLImage[] mismatched = complete.clone();
    mismatched[2] = new GLIntImage(16, 16, GL11.GL_RGBA);
    GLImage[] rebuilt = TextureArray.normalizeLayerMipmaps(mismatched, 128, 128, 8);
    assertEquals(8, rebuilt.length);
    assertEquals(32, rebuilt[2].getWidth());
    assertEquals(32, rebuilt[2].getHeight());
  }

  @Test
  void normalizeLayerMipmapsRejectsInvalidInputs() {
    GLIntImage base = new GLIntImage(16, 16, GL11.GL_RGBA);
    assertThrows(IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(null, 16, 16, 1));
    assertThrows(IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(new GLImage[0], 16, 16, 1));
    assertThrows(
        IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(new GLImage[] {null}, 16, 16, 1));
    assertThrows(
        IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(new GLImage[] {base}, 0, 16, 1));
    assertThrows(
        IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(new GLImage[] {base}, 16, 0, 1));
    assertThrows(
        IllegalArgumentException.class, () -> TextureArray.normalizeLayerMipmaps(new GLImage[] {base}, 16, 16, 0));
  }
}
