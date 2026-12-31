package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.engine.image.GLImage;
import com.oddlabs.tt.engine.image.GLIntImage;
import com.oddlabs.tt.engine.render.state.BlendMode;
import com.oddlabs.tt.engine.render.state.CullMode;
import com.oddlabs.tt.engine.render.state.DepthMode;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.vbo.ByteVBO;
import com.oddlabs.tt.engine.vbo.FloatVBO;
import com.oddlabs.tt.engine.vbo.ShortVBO;
import com.oddlabs.tt.engine.vbo.VertexArray;
import com.oddlabs.util.Color;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;

/// Specialized renderer that handles high-performance 3D sprite rendering using hardware instancing and skeletal
/// skinning. Batches sprites by texture and render state to minimize draw calls and state changes.
public final class InstancedSpriteRenderer implements AutoCloseable {

  private final InstancedSpriteShader shader = new InstancedSpriteShader();
  private final Map<BatchKey, RenderBatch> batches = new HashMap<>();
  private final List<RenderBatch> sortedBatches = new ArrayList<>();
  private final Texture whiteTexture;
  private final Texture respondTexture;
  private final Texture blackEmissiveTexture;

  private static final int INITIAL_SCRATCH_BONES = 48;

  private FloatVBO boneMatrixVBO;
  private final int boneMatrixTboHandle;
  private boolean boneMatrixTboDirty = true;
  private FloatBuffer boneMatrixBuffer;
  private int boneMatrixTexels = 0;
  private Matrix4f[] scratchBones = new Matrix4f[INITIAL_SCRATCH_BONES];
  private final BoneOffsetCache boneOffsetCache = new BoneOffsetCache(512);

  /// Unique batch key identifying a shared sprite list, textures, and render states.
  private record BatchKey(
      SpriteList spriteList,
      Texture texture,
      @Nullable Texture teamTexture,
      @Nullable Texture bumpTexture,
      @Nullable Texture emissiveTexture,
      float emissiveStrength,
      boolean culled,
      float alphaTestValue,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest) {}

  public InstancedSpriteRenderer() {
    whiteTexture = Texture.createSolid1x1(255, 255, 255, 255);

    GLImage respondImage = new GLIntImage(1, 1, GL11.GL_RGBA);
    respondImage.putPixel(0, 0, 0x80808080);
    respondTexture =
        new Texture(
            new GLImage[] {respondImage},
            GL11.GL_RGBA8,
            GL11.GL_NEAREST,
            GL11.GL_NEAREST,
            GL11.GL_REPEAT,
            GL11.GL_REPEAT);
    blackEmissiveTexture = Texture.createSolid1x1(0, 0, 0, 255);

    int initialFloats = 65536;
    boneMatrixBuffer = BufferUtils.createFloatBuffer(initialFloats);
    boneMatrixVBO = new FloatVBO(GL15.GL_STREAM_DRAW, initialFloats);
    boneMatrixTboHandle = GL11.glGenTextures();

    for (int i = 0; i < scratchBones.length; i++) {
      scratchBones[i] = new Matrix4f();
    }
  }

  static Matrix4f[] growScratchBones(Matrix4f[] current, int requiredBones) {
    if (requiredBones <= current.length) {
      return current;
    }
    int newLength = Math.max(current.length * 2, requiredBones);
    Matrix4f[] expanded = Arrays.copyOf(current, newLength);
    for (int i = current.length; i < newLength; i++) {
      expanded[i] = new Matrix4f();
    }
    return expanded;
  }

  Texture getWhiteTexture() {
    return whiteTexture;
  }

  private void ensureBoneCapacity(int requiredFloats) {
    if (requiredFloats > boneMatrixBuffer.capacity()) {
      int newCapacity = Math.max(boneMatrixBuffer.capacity() * 2, requiredFloats);
      FloatBuffer newBuffer = BufferUtils.createFloatBuffer(newCapacity);
      boneMatrixBuffer.position(0);
      boneMatrixBuffer.limit(boneMatrixTexels * 4);
      newBuffer.put(boneMatrixBuffer);
      newBuffer.clear();
      boneMatrixBuffer = newBuffer;

      boneMatrixVBO.close();
      boneMatrixVBO = new FloatVBO(GL15.GL_STREAM_DRAW, newCapacity);
      boneMatrixTboDirty = true;
    }
  }

  public RenderBatch getBatch(
      SpriteList spriteList,
      Texture texture,
      @Nullable Texture teamTexture,
      @Nullable Texture bumpTexture,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest) {
    Sprite sprite = spriteList.getSprite();
    return getBatch(
        spriteList,
        texture,
        teamTexture,
        bumpTexture,
        null,
        sprite.getEmissiveStrength(),
        sprite.isCulled(0),
        sprite.getAlphaTestValue(),
        respond,
        blend,
        depthWrite,
        depthTest);
  }

  RenderBatch getBatch(
      SpriteList spriteList,
      Texture texture,
      @Nullable Texture teamTexture,
      @Nullable Texture bumpTexture,
      @Nullable Texture emissiveTexture,
      float emissiveStrength,
      boolean culled,
      float alphaTestValue,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest) {
    BatchKey key =
        new BatchKey(
            spriteList,
            texture,
            teamTexture,
            bumpTexture,
            emissiveTexture,
            emissiveStrength,
            culled,
            alphaTestValue,
            respond,
            blend,
            depthWrite,
            depthTest);
    return batches.computeIfAbsent(key, RenderBatch::new);
  }

  public int getOrEvaluateBoneOffset(SpriteList spriteList, int animation, float animTicks) {
    if (!spriteList.isSkeletal()) {
      return -1;
    }
    int boneCount = spriteList.getBoneCount();
    if (boneCount <= 0) {
      return -1;
    }

    int cached = boneOffsetCache.get(spriteList, animation, animTicks);
    if (cached != -1) {
      return cached;
    }

    if (boneCount > scratchBones.length) {
      scratchBones = growScratchBones(scratchBones, boneCount);
    }
    spriteList.evaluateSkeleton(animation, animTicks, scratchBones);
    int boneBaseOffset = boneMatrixTexels;
    int neededFloats = boneCount * 16;
    ensureBoneCapacity(boneMatrixTexels * 4 + neededFloats);
    for (int b = 0; b < boneCount; b++) {
      scratchBones[b].get(boneMatrixTexels * 4 + b * 16, boneMatrixBuffer);
    }
    boneMatrixTexels += boneCount * 4;
    boneOffsetCache.put(spriteList, animation, animTicks, boneBaseOffset);
    return boneBaseOffset;
  }

  public void add(
      SpriteList spriteList,
      int animation,
      float animTicks,
      Texture texture,
      @Nullable Texture teamTexture,
      @Nullable Texture bumpTexture,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest,
      Matrix4fc modelMatrix,
      Color color,
      Color decalColor) {
    add(
        spriteList,
        animation,
        animTicks,
        texture,
        teamTexture,
        bumpTexture,
        null,
        spriteList.getSprite().getEmissiveStrength(),
        respond,
        blend,
        depthWrite,
        depthTest,
        modelMatrix,
        color,
        decalColor);
  }

  void add(
      SpriteList spriteList,
      int animation,
      float animTicks,
      Texture texture,
      @Nullable Texture teamTexture,
      @Nullable Texture bumpTexture,
      @Nullable Texture emissiveTexture,
      float emissiveStrength,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest,
      Matrix4fc modelMatrix,
      Color color,
      Color decalColor) {
    int boneBaseOffset = getOrEvaluateBoneOffset(spriteList, animation, animTicks);
    var sprite = spriteList.getSprite();
    var batch =
        getBatch(
            spriteList,
            texture,
            teamTexture,
            bumpTexture,
            emissiveTexture,
            emissiveStrength,
            sprite.isCulled(0),
            sprite.getAlphaTestValue(),
            respond,
            blend,
            depthWrite,
            depthTest);
    batch.addInstance(boneBaseOffset, modelMatrix, color, decalColor);
  }

  public void renderAll(RenderContext context, CameraState cameraState) {
    if (batches.isEmpty()) return;

    if (boneMatrixTexels > 0) {
      boneMatrixVBO.bind();
      boneMatrixBuffer.limit(boneMatrixTexels * 4).position(0);
      GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, boneMatrixBuffer);
    }

    try (var _ = shader.use()) {
      shader.setUniform(shader.locBoneMatrixBuffer, 5);
      context.setTexture(5, boneMatrixTboHandle, GL31.GL_TEXTURE_BUFFER);
      if (boneMatrixTboDirty) {
        GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, boneMatrixVBO.getHandle());
        boneMatrixTboDirty = false;
      }

      sortedBatches.clear();
      for (RenderBatch batch : batches.values()) {
        if (batch.hasInstances()) {
          sortedBatches.add(batch);
        }
      }
      if (!sortedBatches.isEmpty()) {
        sortedBatches.sort(RenderBatch.COMPARATOR);

        for (int i = 0; i < sortedBatches.size(); i++) {
          sortedBatches.get(i).render(context, shader, whiteTexture, respondTexture, blackEmissiveTexture);
        }
      }
    } finally {
      // Restore default state to prevent leakage to other renderers (Sky, Landscape, etc.)
      context.setTexture(3, 0);
      context.setTexture(5, 0, GL31.GL_TEXTURE_BUFFER);
      context.bindVertexArray(0);
      context.setDepthMode(DepthMode.READ_WRITE);
      context.setBlendMode(BlendMode.NONE);
      context.setCullMode(CullMode.BACK);
      context.setSampleAlphaToCoverage(false);
      context.setDrawBuffers(true);
      context.setColorMask(true, true, true, true);
      clear();
    }
  }

  public void clear() {
    for (RenderBatch batch : batches.values()) {
      batch.clear();
    }
    boneMatrixTexels = 0;
    boneMatrixBuffer.clear();
    boneOffsetCache.clear();
  }

  @Override
  public void close() {
    for (RenderBatch batch : batches.values()) {
      batch.close();
    }
    batches.clear();
    sortedBatches.clear();
    shader.close();
    whiteTexture.close();
    respondTexture.close();
    blackEmissiveTexture.close();
    boneMatrixVBO.close();
    GL11.glDeleteTextures(boneMatrixTboHandle);
  }

  /// Manages grouped instance buffer data and draw call submission for identical batch keys.
  public static final class RenderBatch implements AutoCloseable {
    private final BatchKey key;
    private @Nullable InstanceGroup group;

    // mat4 (16) + color (4) + decalColor (4) + maskColor (4) + boneBaseOffset (1)
    private static final int FLOATS_PER_INSTANCE = 16 + 4 + 4 + 4 + 1;

    private static class InstanceGroup implements AutoCloseable {
      private final SpriteList spriteList;
      private FloatVBO vbo;
      private final VertexArray vao;
      private FloatBuffer buffer;
      private int count = 0;
      private int capacity = 32;

      InstanceGroup(BatchKey key, int floatsPerInstance) {
        this.spriteList = key.spriteList;
        this.buffer = BufferUtils.createFloatBuffer(capacity * floatsPerInstance);
        this.vbo = new FloatVBO(GL15.GL_STREAM_DRAW, capacity * floatsPerInstance);

        this.vao = new VertexArray();
        vao.bind();

        ShortVBO ibo = spriteList.getIndices();
        FloatVBO positionsVBO = spriteList.getPositions();
        FloatVBO normalsVBO = spriteList.getNormals();
        FloatVBO texCoordVBO = spriteList.getTexcoords();

        ibo.bind();

        // Position (Location 0)
        positionsVBO.bind();
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0L);

        // Normal (Location 1)
        normalsVBO.bind();
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 3, GL11.GL_FLOAT, false, 0, 0L);

        // TexCoord (Location 2)
        texCoordVBO.bind();
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, 0, 0L);

        // If skeletal: Bone Indices (Location 3) and Bone Weights (Location 11)
        if (spriteList.isSkeletal()) {
          ByteVBO boneIndicesVBO = spriteList.getBoneIndices();
          FloatVBO boneWeightsVBO = spriteList.getBoneWeights();

          if (boneIndicesVBO != null) {
            boneIndicesVBO.bind();
            GL20.glEnableVertexAttribArray(3);
            GL30.glVertexAttribIPointer(3, 4, GL11.GL_UNSIGNED_BYTE, 0, 0L);
          }
          if (boneWeightsVBO != null) {
            boneWeightsVBO.bind();
            GL20.glEnableVertexAttribArray(11);
            GL20.glVertexAttribPointer(11, 4, GL11.GL_FLOAT, false, 0, 0L);
          }
        }

        setupInstanceAttributes();

        vao.unbind();
      }

      private void setupInstanceAttributes() {
        vbo.bind();
        int instanceStride = FLOATS_PER_INSTANCE * Float.BYTES;

        // Model Matrix (Locations 4-7)
        for (int i = 0; i < 4; i++) {
          int loc = 4 + i;
          GL20.glEnableVertexAttribArray(loc);
          GL20.glVertexAttribPointer(loc, 4, GL11.GL_FLOAT, false, instanceStride, (long) i * 4 * Float.BYTES);
          GL33.glVertexAttribDivisor(loc, 1);
        }

        // Color (Location 8)
        int colorLoc = 8;
        GL20.glEnableVertexAttribArray(colorLoc);
        GL20.glVertexAttribPointer(colorLoc, 4, GL11.GL_FLOAT, false, instanceStride, 16 * Float.BYTES);
        GL33.glVertexAttribDivisor(colorLoc, 1);

        // Decal Color (Location 9)
        int decalColorLoc = 9;
        GL20.glEnableVertexAttribArray(decalColorLoc);
        GL20.glVertexAttribPointer(decalColorLoc, 4, GL11.GL_FLOAT, false, instanceStride, 20 * Float.BYTES);
        GL33.glVertexAttribDivisor(decalColorLoc, 1);

        // Mask Color (Location 12)
        int maskColorLoc = 12;
        GL20.glEnableVertexAttribArray(maskColorLoc);
        GL20.glVertexAttribPointer(maskColorLoc, 4, GL11.GL_FLOAT, false, instanceStride, 24 * Float.BYTES);
        GL33.glVertexAttribDivisor(maskColorLoc, 1);

        // Bone Base Offset (Location 10)
        int boneOffsetLoc = 10;
        GL20.glEnableVertexAttribArray(boneOffsetLoc);
        GL20.glVertexAttribPointer(boneOffsetLoc, 1, GL11.GL_FLOAT, false, instanceStride, 28 * Float.BYTES);
        GL33.glVertexAttribDivisor(boneOffsetLoc, 1);
      }

      void add(int boneBaseOffset, Matrix4fc modelMatrix, Color color, Color decalColor) {
        add(
            boneBaseOffset,
            modelMatrix,
            color.r(),
            color.g(),
            color.b(),
            color.a(),
            decalColor.r(),
            decalColor.g(),
            decalColor.b(),
            decalColor.a());
      }

      void add(
          int boneBaseOffset,
          Matrix4fc modelMatrix,
          float r,
          float g,
          float b,
          float a,
          float dr,
          float dg,
          float db,
          float da) {
        add(boneBaseOffset, modelMatrix, r, g, b, a, dr, dg, db, da, dr, dg, db, da);
      }

      void add(
          int boneBaseOffset,
          Matrix4fc modelMatrix,
          float r,
          float g,
          float b,
          float a,
          float dr,
          float dg,
          float db,
          float da,
          Color maskColor) {
        float mr;
        float mg;
        float mb;
        if (maskColor instanceof Color.Linear linear) {
          mr = linear.r();
          mg = linear.g();
          mb = linear.b();
        } else {
          mr = Color.toLinear(maskColor.r());
          mg = Color.toLinear(maskColor.g());
          mb = Color.toLinear(maskColor.b());
        }
        add(boneBaseOffset, modelMatrix, r, g, b, a, dr, dg, db, da, mr, mg, mb, maskColor.a());
      }

      private void add(
          int boneBaseOffset,
          Matrix4fc modelMatrix,
          float r,
          float g,
          float b,
          float a,
          float dr,
          float dg,
          float db,
          float da,
          float mr,
          float mg,
          float mb,
          float ma) {
        if (count >= capacity) {
          int newCapacity = capacity * 2;
          FloatBuffer newBuffer = BufferUtils.createFloatBuffer(newCapacity * FLOATS_PER_INSTANCE);
          buffer.position(0);
          buffer.limit(count * FLOATS_PER_INSTANCE);
          newBuffer.put(buffer);
          buffer = newBuffer;

          vbo.close();
          vbo = new FloatVBO(GL15.GL_STREAM_DRAW, newCapacity * FLOATS_PER_INSTANCE);
          vbo.orphan();

          vao.bind();
          setupInstanceAttributes();
          vao.unbind();

          capacity = newCapacity;
        }

        int base = count * FLOATS_PER_INSTANCE;
        modelMatrix.get(base, buffer);
        buffer.put(base + 16, r);
        buffer.put(base + 17, g);
        buffer.put(base + 18, b);
        buffer.put(base + 19, a);
        buffer.put(base + 20, dr);
        buffer.put(base + 21, dg);
        buffer.put(base + 22, db);
        buffer.put(base + 23, da);
        buffer.put(base + 24, mr);
        buffer.put(base + 25, mg);
        buffer.put(base + 26, mb);
        buffer.put(base + 27, ma);
        buffer.put(base + 28, (float) boneBaseOffset);

        count++;
      }

      void upload(RenderContext context) {
        vbo.bind();
        vbo.orphan();
        buffer.limit(count * FLOATS_PER_INSTANCE).position(0);
        GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, buffer);
      }

      void draw(RenderContext context, boolean culled) {
        vao.bind();
        Sprite sprite = spriteList.getSprite();
        context.setCullMode(culled ? CullMode.BACK : CullMode.NONE);
        GL31.glDrawElementsInstanced(
            GL11.GL_TRIANGLES, sprite.getTriangleCount() * 3, GL11.GL_UNSIGNED_SHORT, 0L, count);
      }

      void clear() {
        count = 0;
        buffer.clear();
      }

      @Override
      public void close() {
        vao.close();
        vbo.close();
      }
    }

    private static final Comparator<RenderBatch> COMPARATOR =
        (b1, b2) -> {
          BatchKey k1 = b1.key;
          BatchKey k2 = b2.key;
          if (k1.blend != k2.blend) {
            return k1.blend ? 1 : -1;
          }
          int t1 = k1.texture != null ? k1.texture.getHandle() : 0;
          int t2 = k2.texture != null ? k2.texture.getHandle() : 0;
          if (t1 != t2) {
            return Integer.compare(t1, t2);
          }
          int s1 = System.identityHashCode(k1.spriteList);
          int s2 = System.identityHashCode(k2.spriteList);
          if (s1 != s2) {
            return Integer.compare(s1, s2);
          }
          int tm1 = k1.teamTexture != null ? k1.teamTexture.getHandle() : 0;
          int tm2 = k2.teamTexture != null ? k2.teamTexture.getHandle() : 0;
          if (tm1 != tm2) {
            return Integer.compare(tm1, tm2);
          }
          int bp1 = k1.bumpTexture != null ? k1.bumpTexture.getHandle() : 0;
          int bp2 = k2.bumpTexture != null ? k2.bumpTexture.getHandle() : 0;
          if (bp1 != bp2) {
            return Integer.compare(bp1, bp2);
          }
          int em1 = k1.emissiveTexture != null ? k1.emissiveTexture.getHandle() : 0;
          int em2 = k2.emissiveTexture != null ? k2.emissiveTexture.getHandle() : 0;
          if (em1 != em2) {
            return Integer.compare(em1, em2);
          }
          return Float.compare(k1.emissiveStrength, k2.emissiveStrength);
        };

    private RenderBatch(BatchKey key) {
      this.key = key;
    }

    public void addInstance(int boneBaseOffset, Matrix4fc modelMatrix, Color color, Color decalColor) {
      if (group == null) {
        group = new InstanceGroup(key, FLOATS_PER_INSTANCE);
      }
      group.add(boneBaseOffset, modelMatrix, color, decalColor);
    }

    public void addInstance(
        int boneBaseOffset,
        Matrix4fc modelMatrix,
        float r,
        float g,
        float b,
        float a,
        float dr,
        float dg,
        float db,
        float da) {
      if (group == null) {
        group = new InstanceGroup(key, FLOATS_PER_INSTANCE);
      }
      group.add(boneBaseOffset, modelMatrix, r, g, b, a, dr, dg, db, da);
    }

    public void addInstance(
        int boneBaseOffset,
        Matrix4fc modelMatrix,
        float r,
        float g,
        float b,
        float a,
        float dr,
        float dg,
        float db,
        float da,
        Color maskColor) {
      if (group == null) {
        group = new InstanceGroup(key, FLOATS_PER_INSTANCE);
      }
      group.add(boneBaseOffset, modelMatrix, r, g, b, a, dr, dg, db, da, maskColor);
    }

    public void addInstance(Matrix4fc modelMatrix, Color color, Color decalColor) {
      addInstance(-1, modelMatrix, color, decalColor);
    }

    boolean hasInstances() {
      return group != null && group.count > 0;
    }

    void render(
        RenderContext context,
        InstancedSpriteShader shader,
        Texture whiteTexture,
        Texture respondTexture,
        Texture blackEmissiveTexture) {
      if (group == null || group.count == 0) return;

      SpriteList spriteList = key.spriteList;
      Sprite sprite = spriteList.getSprite();
      setupTextures(context, shader, sprite, whiteTexture, respondTexture, blackEmissiveTexture);

      group.upload(context);

      if (key.respond) {
        try (var _ = context.withColorMask(false, false, false, false);
            var _ = context.withDepthMode(DepthMode.READ_WRITE);
            var _ = context.withDepthFunc(GL11.GL_LEQUAL);
            var _ = context.withBlendMode(BlendMode.NONE);
            var _ = context.withSampleAlphaToCoverage(false);
            var _ = context.withDrawBuffers(false)) {
          group.draw(context, key.culled);
        }

        try (var _ = context.withColorMask(true, true, true, true);
            var _ = context.withDepthMode(DepthMode.READ_ONLY);
            var _ = context.withDepthFunc(GL11.GL_EQUAL);
            var _ = context.withBlendMode(BlendMode.ALPHA);
            var _ = context.withSampleAlphaToCoverage(false);
            var _ = context.withDrawBuffers(true)) {
          group.draw(context, key.culled);
        }
      } else {
        context.setDepthMode(
            key.depthTest ? key.depthWrite ? DepthMode.READ_WRITE : DepthMode.READ_ONLY : DepthMode.NONE);

        if (key.blend) {
          context.setBlendMode(BlendMode.ALPHA);
          context.setSampleAlphaToCoverage(false);
          group.draw(context, key.culled);
        } else {
          context.setBlendMode(BlendMode.NONE);
          try (var _ = context.withSampleAlphaToCoverage(true)) {
            group.draw(context, key.culled);
          }
        }
      }
    }

    private void setupTextures(
        RenderContext context,
        InstancedSpriteShader shader,
        Sprite sprite,
        Texture whiteTexture,
        Texture respondTexture,
        Texture blackEmissiveTexture) {
      context.setTexture(0, key.texture);
      shader.setUniform(shader.locTexture0, 0);

      boolean useLighting = DebugFlags.draw_light && sprite.lighted;
      shader.setUniform(shader.locEnableLighting, useLighting);
      shader.setUniform(shader.locReplaceMode, !useLighting && !sprite.modulate_color);
      shader.setUniform(shader.locDesaturate, key.respond ? 0.5f : 0.0f);

      if (sprite.modulate_color) {
        shader.setUniform(shader.locModulateColor, true);
        shader.setUniform(shader.locEnableTeamColor, false);
        shader.setUniform(shader.locAlphaTestValue, 0.0f);
      } else {
        shader.setUniform(shader.locModulateColor, false);
        shader.setUniform(shader.locAlphaTestValue, key.respond ? 0.5f : key.alphaTestValue);
        if (key.teamTexture != null || key.respond) {
          shader.setUniform(shader.locEnableTeamColor, true);
          Texture teamTexture = key.respond ? respondTexture : key.teamTexture;
          context.setTexture(1, teamTexture);
          shader.setUniform(shader.locTexture1, 1);
        } else {
          shader.setUniform(shader.locEnableTeamColor, false);
        }
      }

      if (key.bumpTexture != null) {
        shader.setUniform(shader.locEnableNormalMap, true);
        context.setTexture(2, key.bumpTexture);
        shader.setUniform(shader.locNormalMap, 2);
      } else {
        shader.setUniform(shader.locEnableNormalMap, false);
      }

      context.setTexture(3, key.emissiveTexture != null ? key.emissiveTexture : blackEmissiveTexture);
      shader.setUniform(shader.locEmissiveStrength, key.emissiveStrength);
    }

    void clear() {
      if (group != null) {
        group.clear();
      }
    }

    @Override
    public void close() {
      if (group != null) {
        group.close();
        group = null;
      }
    }
  }
}
