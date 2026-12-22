package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.engine.render.state.BlendMode;
import com.oddlabs.tt.engine.render.state.CullMode;
import com.oddlabs.tt.engine.render.state.DepthMode;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.render.state.ScopedState;
import com.oddlabs.tt.engine.vbo.FloatVBO;
import com.oddlabs.tt.engine.vbo.ShortVBO;
import com.oddlabs.tt.engine.vbo.VertexArray;
import com.oddlabs.util.Color;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;

/// Renders textured decals such as dynamic shadows and selection halos using hardware instancing.
public final class DecalRenderer implements AutoCloseable {

  private final DecalShader shader = new DecalShader();
  private final VertexArray vao;
  private final FloatVBO meshVBO;
  private final ShortVBO meshIBO;
  private final FloatVBO instanceVBO;

  public static final int HALO_LUT_RESOLUTION = 256;

  private static final int MAX_INSTANCES = 2048;
  private static final int FLOATS_PER_INSTANCE =
      2 + 1 + 4 + 1 + 1 + 1 + 1 + 1; // Pos(2)+Size(1)+Color(4)+Pat(1)+Off(1)+Layer(1)+Flags(1)+ShadowOp(1)
  private final FloatBuffer instanceBuffer;

  private int instanceCount = 0;

  private static final int HEIGHT_MAP_UNIT = 1;
  private static final int RADIAL_ARRAY_UNIT = 2;
  private static final int DECAL_2D_ARRAY_UNIT = 3;
  private static final int GRID_SIZE = 16; // 16x16 grid (tight terrain conforming, 450 triangles vs 1,922)
  private static final int VERTEX_COUNT = GRID_SIZE * GRID_SIZE;
  private static final int INDEX_COUNT = (GRID_SIZE - 1) * (GRID_SIZE - 1) * 6;

  private final DecalTextureArray radialTextures = new DecalTextureArray(RADIAL_ARRAY_UNIT);
  private final DecalTextureArray decalTextures = new DecalTextureArray(DECAL_2D_ARRAY_UNIT);

  public DecalRenderer() {
    this.vao = new VertexArray();
    this.vao.bind();

    // 1. Setup Mesh (Grid)
    // Position (2 floats)
    this.meshVBO = new FloatVBO(GL15.GL_STATIC_DRAW, VERTEX_COUNT * 2);
    FloatBuffer vertices = BufferUtils.createFloatBuffer(VERTEX_COUNT * 2);
    float step = 1.0f / (GRID_SIZE - 1);
    for (int y = 0; y < GRID_SIZE; y++) {
      for (int x = 0; x < GRID_SIZE; x++) {
        vertices.put(x * step - 0.5f);
        vertices.put(y * step - 0.5f);
      }
    }
    vertices.flip();
    this.meshVBO.put(vertices);

    GL20.glEnableVertexAttribArray(0);
    GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0);

    // Indices
    this.meshIBO = new ShortVBO(GL15.GL_STATIC_DRAW, INDEX_COUNT);
    ShortBuffer indices = BufferUtils.createShortBuffer(INDEX_COUNT);
    for (int y = 0; y < GRID_SIZE - 1; y++) {
      for (int x = 0; x < GRID_SIZE - 1; x++) {
        short topLeft = (short) (y * GRID_SIZE + x);
        short topRight = (short) (topLeft + 1);
        short bottomLeft = (short) ((y + 1) * GRID_SIZE + x);
        short bottomRight = (short) (bottomLeft + 1);

        indices.put(topLeft).put(bottomLeft).put(topRight);
        indices.put(topRight).put(bottomLeft).put(bottomRight);
      }
    }
    indices.flip();
    this.meshIBO.put(indices);

    // 2. Setup Instance Buffer
    this.instanceVBO = new FloatVBO(GL15.GL_STREAM_DRAW, MAX_INSTANCES * FLOATS_PER_INSTANCE);
    this.instanceBuffer = BufferUtils.createFloatBuffer(MAX_INSTANCES * FLOATS_PER_INSTANCE);

    // Instance Attributes
    int stride = FLOATS_PER_INSTANCE * Float.BYTES;

    // in_InstancePos (Loc 4, 2 floats)
    GL20.glEnableVertexAttribArray(4);
    GL20.glVertexAttribPointer(4, 2, GL11.GL_FLOAT, false, stride, 0);
    GL33.glVertexAttribDivisor(4, 1);

    // in_InstanceSize (Loc 5, 1 float)
    GL20.glEnableVertexAttribArray(5);
    GL20.glVertexAttribPointer(5, 1, GL11.GL_FLOAT, false, stride, 2 * Float.BYTES);
    GL33.glVertexAttribDivisor(5, 1);

    // in_InstanceColor (Loc 3, 4 floats)
    GL20.glEnableVertexAttribArray(3);
    GL20.glVertexAttribPointer(3, 4, GL11.GL_FLOAT, false, stride, 3 * Float.BYTES);
    GL33.glVertexAttribDivisor(3, 1);

    // in_InstancePattern (Loc 6, 1 float)
    GL20.glEnableVertexAttribArray(6);
    GL20.glVertexAttribPointer(6, 1, GL11.GL_FLOAT, false, stride, 7 * Float.BYTES);
    GL33.glVertexAttribDivisor(6, 1);

    // in_InstanceOffsetScale (Loc 7, 1 float)
    GL20.glEnableVertexAttribArray(7);
    GL20.glVertexAttribPointer(7, 1, GL11.GL_FLOAT, false, stride, 8 * Float.BYTES);
    GL33.glVertexAttribDivisor(7, 1);

    // in_InstanceTextureLayer (Loc 8, 1 float)
    GL20.glEnableVertexAttribArray(8);
    GL20.glVertexAttribPointer(8, 1, GL11.GL_FLOAT, false, stride, 9 * Float.BYTES);
    GL33.glVertexAttribDivisor(8, 1);

    // in_InstanceFlags (Loc 9, 1 float)
    GL20.glEnableVertexAttribArray(9);
    GL20.glVertexAttribPointer(9, 1, GL11.GL_FLOAT, false, stride, 10 * Float.BYTES);
    GL33.glVertexAttribDivisor(9, 1);

    // in_InstanceShadowOpacity (Loc 10, 1 float)
    GL20.glEnableVertexAttribArray(10);
    GL20.glVertexAttribPointer(10, 1, GL11.GL_FLOAT, false, stride, 11 * Float.BYTES);
    GL33.glVertexAttribDivisor(10, 1);

    this.vao.unbind();
  }

  public void clear() {
    instanceCount = 0;
    instanceBuffer.clear();
  }

  private int setupCount = 0;
  private @Nullable ScopedState shaderState = null;
  private @Nullable ScopedState blendState = null;
  private @Nullable ScopedState depthState = null;
  private @Nullable ScopedState cullState = null;

  public ScopedState setup(RenderContext context, Texture heightTexture, Matrix4fc modelView) {
    if (setupCount == 0) {
      shaderState = shader.use();

      shader.setUniform(shader.locModelViewMatrix, modelView);

      shader.setUniform(shader.locDepthBias, 0.08f);

      context.setTexture(HEIGHT_MAP_UNIT, heightTexture);
      shader.setUniform(shader.locHeightMap, HEIGHT_MAP_UNIT);

      shader.setUniform(shader.locRadialArray, RADIAL_ARRAY_UNIT);
      shader.setUniform(shader.locDecalArray, DECAL_2D_ARRAY_UNIT);
      // Render State: Use Premultiplied blending for stable color/shadow combination.
      blendState = context.withBlendMode(BlendMode.PREMULTIPLIED);
      depthState = context.withDepthMode(DepthMode.READ_ONLY);
      cullState = context.withCullMode(CullMode.NONE);

      // Bias to prevent Z-fighting with terrain
      GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
      GL11.glPolygonOffset(-16.0f, -32.0f);
    }
    setupCount++;

    return () -> {
      setupCount--;
      if (setupCount == 0) {
        flush(context);
        context.setTexture(RADIAL_ARRAY_UNIT, null);
        context.setTexture(DECAL_2D_ARRAY_UNIT, null);
        context.setTexture(HEIGHT_MAP_UNIT, null);
        if (shaderState != null) {
          shaderState.close();
          shaderState = null;
        }
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);

        if (cullState != null) {
          cullState.close();
          cullState = null;
        }
        if (depthState != null) {
          depthState.close();
          depthState = null;
        }
        if (blendState != null) {
          blendState.close();
          blendState = null;
        }
      }
    };
  }

  /// Draws the specified decal texture with the provided tint and pattern at the specified position and size.
  public void draw(
      RenderContext context,
      Texture texture,
      float x,
      float y,
      float size,
      Color.Linear color,
      float patternVal,
      float shadowOffsetScale,
      boolean radial,
      float shadowOpacity) {
    if (instanceCount >= MAX_INSTANCES) {
      flush(context);
    }
    int layer = (radial ? radialTextures : decalTextures).getOrAssignLayer(texture);

    instanceBuffer.put(x);
    instanceBuffer.put(y);
    instanceBuffer.put(size);
    instanceBuffer.put(color.r());
    instanceBuffer.put(color.g());
    instanceBuffer.put(color.b());
    instanceBuffer.put(color.a());
    instanceBuffer.put(patternVal);
    instanceBuffer.put(shadowOffsetScale);
    instanceBuffer.put((float) layer);
    instanceBuffer.put(radial ? 1.0f : 0.0f);
    instanceBuffer.put(shadowOpacity);
    instanceCount++;
  }

  private void flush(RenderContext context) {
    if (instanceCount == 0) return;

    radialTextures.bind(context);
    decalTextures.bind(context);

    vao.bind();
    instanceVBO.bind();
    instanceBuffer.flip();
    instanceVBO.put(instanceBuffer);

    GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, INDEX_COUNT, GL11.GL_UNSIGNED_SHORT, 0, instanceCount);

    vao.unbind();

    // Reset for next batch
    instanceCount = 0;
    instanceBuffer.clear();
  }

  @Override
  public void close() {
    radialTextures.close();
    decalTextures.close();
    shader.close(); // Dispose shader program
    vao.close();
    meshVBO.close();
    meshIBO.close();
    instanceVBO.close();
  }
}
