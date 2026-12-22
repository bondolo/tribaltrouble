package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.engine.image.GLImage;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.util.Utils;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/// Lazily builds and binds a `GL_TEXTURE_2D_ARRAY` pool for decal textures of compatible layout.
final class DecalTextureArray implements AutoCloseable {

  @FunctionalInterface
  interface ArrayFactory {
    Texture build(int width, int height, Map<Integer, GLImage[]> sources);
  }

  private final int textureUnit;
  private final ArrayFactory factory;
  private final IdentityHashMap<Texture, Integer> textureToLayer = new IdentityHashMap<>();
  private final Map<Integer, GLImage[]> layerSources = new HashMap<>();
  private int targetWidth = 0;
  private int targetHeight = 0;
  private boolean dirty = false;
  private @Nullable Texture textureArray;

  DecalTextureArray(int textureUnit) {
    this(textureUnit, DecalTextureArray::createTextureArray);
  }

  DecalTextureArray(int textureUnit, ArrayFactory factory) {
    this.textureUnit = textureUnit;
    this.factory = factory;
  }

  private static Texture createTextureArray(int width, int height, Map<Integer, GLImage[]> sources) {
    TextureArray array =
        new TextureArray(
            width,
            height,
            sources.size(),
            GL11.GL_RGBA8,
            GL11.GL_LINEAR_MIPMAP_LINEAR,
            GL11.GL_LINEAR,
            GL12.GL_CLAMP_TO_EDGE);
    array.build(sources, GL11.GL_RGBA8);
    return array;
  }

  int getOrAssignLayer(Texture texture) {
    Integer existing = textureToLayer.get(texture);
    if (existing != null) {
      return existing;
    }

    @Nullable GLImage @Nullable [] mipmaps = texture.getSourceMipmaps();
    if (mipmaps == null || mipmaps.length == 0 || mipmaps[0] == null) {
      if (texture.getSourceDXT() != null) {
        throw new IllegalArgumentException("Compressed DXT textures are not supported for decal texture arrays.");
      }
      throw new IllegalArgumentException("Decal texture must retain CPU source mipmaps for TextureArray upload.");
    }

    int layer = layerSources.size();
    layerSources.put(layer, mipmaps);
    textureToLayer.put(texture, layer);
    targetWidth = Math.max(targetWidth, Utils.nextPowerOf2(mipmaps[0].getWidth()));
    targetHeight = Math.max(targetHeight, Utils.nextPowerOf2(mipmaps[0].getHeight()));
    dirty = true;
    return layer;
  }

  void bind(RenderContext context) {
    if (dirty) {
      rebuild(context);
    }
    if (textureArray != null) {
      context.setTexture(textureUnit, textureArray);
    } else {
      context.setTexture(textureUnit, 0, GL30.GL_TEXTURE_2D_ARRAY);
    }
  }

  private void rebuild(RenderContext context) {
    if (textureArray != null) {
      textureArray.close();
      textureArray = null;
    }
    if (layerSources.isEmpty()) {
      dirty = false;
      return;
    }

    // Ensure the target unit is active even if boundTextures already records (0, GL_TEXTURE_2D_ARRAY),
    // so raw glBindTexture calls inside TextureArray cannot clobber another texture unit.
    context.setTexture(textureUnit, 0, GL30.GL_TEXTURE_2D_ARRAY);
    context.setActiveTexture(textureUnit);
    textureArray = factory.build(targetWidth, targetHeight, Collections.unmodifiableMap(layerSources));
    dirty = false;
  }

  @Override
  public void close() {
    if (textureArray != null) {
      textureArray.close();
      textureArray = null;
    }
    textureToLayer.clear();
    layerSources.clear();
    targetWidth = 0;
    targetHeight = 0;
    dirty = false;
  }
}
