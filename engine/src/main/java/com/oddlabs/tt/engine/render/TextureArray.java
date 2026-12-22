package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.engine.image.GLImage;
import com.oddlabs.tt.engine.util.GLUtils;
import java.nio.ByteBuffer;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/// Represents a 2D Array Texture (GL_TEXTURE_2D_ARRAY).
public final class TextureArray extends Texture {
  private final int depth;
  private final int numLevels;

  public TextureArray(int width, int height, int depth, int internal_format, int min_filter, int mag_filter, int wrap) {
    super(
        GL30.GL_TEXTURE_2D_ARRAY,
        width,
        height,
        min_filter,
        mag_filter,
        wrap,
        wrap,
        computeLevelCount(width, height, min_filter) - 1);
    if (depth <= 0) {
      throw new IllegalArgumentException("Depth must be positive: " + depth);
    }
    this.depth = depth;
    this.numLevels = computeLevelCount(width, height, min_filter);

    int format =
        switch (internal_format) {
          case GL11.GL_RGB, GL11.GL_RGB8 -> GL11.GL_RGB;
          case GL11.GL_RED, GL30.GL_R8 -> GL11.GL_RED;
          default -> GL11.GL_RGBA;
        };

    // Pre-allocate storage for all active mipmap levels to ensure we can build it level-by-level.
    GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, getHandle());
    for (int level = 0; level < numLevels; level++) {
      int levelWidth = Math.max(1, width >> level);
      int levelHeight = Math.max(1, height >> level);
      GL12.glTexImage3D(
          GL30.GL_TEXTURE_2D_ARRAY,
          level,
          internal_format,
          levelWidth,
          levelHeight,
          depth,
          0,
          format,
          GL11.GL_UNSIGNED_BYTE,
          (ByteBuffer) null);
    }
    GLUtils.checkAndThrow("TextureArray storage allocation");
  }

  private static boolean isMipmappedFilter(int minFilter) {
    return switch (minFilter) {
      case GL11.GL_NEAREST_MIPMAP_NEAREST,
          GL11.GL_LINEAR_MIPMAP_NEAREST,
          GL11.GL_NEAREST_MIPMAP_LINEAR,
          GL11.GL_LINEAR_MIPMAP_LINEAR ->
          true;
      default -> false;
    };
  }

  static int computeLevelCount(int width, int height, int minFilter) {
    if (width <= 0 || height <= 0) {
      throw new IllegalArgumentException("Width and height must be positive: " + width + "x" + height);
    }
    return isMipmappedFilter(minFilter) ? (32 - Integer.numberOfLeadingZeros(Math.max(width, height))) : 1;
  }

  static GLImage[] normalizeLayerMipmaps(
      @Nullable GLImage @Nullable [] source, int targetWidth, int targetHeight, int numLevels) {
    if (targetWidth <= 0 || targetHeight <= 0 || numLevels <= 0) {
      throw new IllegalArgumentException(
          "Target dimensions and level count must be positive: " + targetWidth + "x" + targetHeight + "x" + numLevels);
    }
    if (source == null || source.length == 0 || source[0] == null) {
      throw new IllegalArgumentException("Layer source mipmaps must be non-empty");
    }
    GLImage base = source[0];
    if (base.getWidth() != targetWidth || base.getHeight() != targetHeight) {
      GLImage scaled = base.scale(targetWidth, targetHeight);
      return numLevels > 1 ? scaled.createMipMaps() : new GLImage[] {scaled};
    }
    if (numLevels == 1) {
      return new GLImage[] {base};
    }
    if (source.length >= numLevels && hasMatchingMipDimensions(source, targetWidth, targetHeight, numLevels)) {
      return source;
    }
    return base.createMipMaps();
  }

  private static boolean hasMatchingMipDimensions(
      @Nullable GLImage[] source, int targetWidth, int targetHeight, int numLevels) {
    for (int level = 0; level < numLevels; level++) {
      GLImage mip = source[level];
      int expectedWidth = Math.max(1, targetWidth >> level);
      int expectedHeight = Math.max(1, targetHeight >> level);
      if (mip == null || mip.getWidth() != expectedWidth || mip.getHeight() != expectedHeight) {
        return false;
      }
    }
    return true;
  }

  /// Builds the texture array from a map of slot indices to image mipmaps. All layers for a given level are uploaded at
  /// once to avoid alignment issues with compressed formats.
  public void build(Map<Integer, GLImage[]> sources, int internal_format) {
    GLImage[][] normalizedLayers = new GLImage[depth][];
    for (int layer = 0; layer < depth; layer++) {
      GLImage[] source = sources.get(layer);
      if (source == null) {
        throw new IllegalArgumentException("Missing source for layer " + layer);
      }
      normalizedLayers[layer] = normalizeLayerMipmaps(source, getWidth(), getHeight(), numLevels);
    }

    GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, getHandle());
    GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);

    int format = GL11.GL_RGBA;
    int type = GL11.GL_UNSIGNED_BYTE;

    for (int level = 0; level < numLevels; level++) {
      int levelWidth = Math.max(1, getWidth() >> level);
      int levelHeight = Math.max(1, getHeight() >> level);

      // Stitch all layers for this level into one big buffer
      ByteBuffer levelBuffer = BufferUtils.createByteBuffer(levelWidth * levelHeight * depth * Integer.BYTES);

      for (int layer = 0; layer < depth; layer++) {
        GLImage mip = normalizedLayers[layer][level];
        ByteBuffer pixels = mip.getPixels();
        pixels.rewind();
        levelBuffer.put(pixels);
      }
      levelBuffer.flip();

      GL12.glTexImage3D(
          GL30.GL_TEXTURE_2D_ARRAY,
          level,
          internal_format,
          levelWidth,
          levelHeight,
          depth,
          0,
          format,
          type,
          levelBuffer);
    }
    GLUtils.checkAndThrow("TextureArray build");
  }

  @Override
  public int getDepth() {
    return depth;
  }
}
