package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.NativeResource;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.FBO;
import com.oddlabs.tt.engine.render.OffscreenGlContext;
import com.oddlabs.tt.engine.render.RenderConfig;
import com.oddlabs.tt.engine.render.Sprite;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.Texture;
import com.oddlabs.tt.engine.render.state.GLRenderContext;
import com.oddlabs.tt.engine.render.state.GlobalUniforms;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.render.state.SceneLighting;
import com.oddlabs.tt.engine.resource.GeometryFormat;
import com.oddlabs.tt.engine.resource.Resources;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.tt.engine.resource.TextureFile;
import com.oddlabs.util.Color;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/// Offscreen OpenGL 4.1 Core tests for {@link PlacingRenderer} PBR/team-mask shading and packaged asset VRAM/decode
/// telemetry.
@NullMarked
final class PlacingRendererGlTest {

  private static final int TARGET_SIZE = 64;
  private static final List<String> GUI_PNG_PATHS =
      List.of(
          "/textures/gui/gui",
          "/textures/gui/icons",
          "/textures/gui/mainmenu",
          "/textures/gui/startup",
          "/textures/gui/oddlabs",
          "/textures/gui/native_campaign",
          "/textures/gui/viking_campaign",
          "/textures/gui/tt_mainform_logo",
          "/textures/gui/tt_mainform_logo_de");

  @Test
  void placingRendererWritesTeamMaskForNonModulatedSpritesAndSkipsForModulated() throws IOException {
    GeometryBounds bounds = GeometryBounds.load();
    GeometryBounds.ModelBounds quartersBounds = bounds.model("vikings/quarters/built");

    try (OffscreenGlContext gl = OffscreenGlContext.createIfSupported();
        GLRenderContext context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            Resources.clearResources();
            NativeResource.processCleanupTasks();
            OffscreenGlContext.clearGlErrors();

            SpriteFile pbrFile =
                new SpriteFile(
                    "vikings/quarters/built", quartersBounds, RenderConfig.NO_MIPMAP_CUTOFF, true, true, true, false);
            SpriteFile modulatedFile =
                new SpriteFile(
                    "vikings/quarters/built", quartersBounds, RenderConfig.NO_MIPMAP_CUTOFF, true, true, true, true);

            try (PlacingRenderer renderer = new PlacingRenderer();
                SpriteList pbrList = new SpriteList(pbrFile);
                SpriteList modulatedList = new SpriteList(modulatedFile);
                FBO target = FBO.createSceneFBO(TARGET_SIZE, TARGET_SIZE)) {

              Sprite pbrSprite = pbrList.getSprite();
              assertTrue(pbrSprite.hasTeamDecal(), "Expected vikings/quarters/built to have team decal");

              GlobalUniforms uniforms = new GlobalUniforms();
              CameraState camera = new CameraState();
              camera.setCamera(0f, 0f, 20f, -(float) Math.PI / 2f, 0f);
              camera.setView(new Matrix4f().ortho(-10f, 10f, -10f, 10f, -50f, 50f), TARGET_SIZE, TARGET_SIZE);
              uniforms.update(context, camera, 0f, 0f, null, SceneLighting.CANONICAL);

              Color.Linear placeColor = Color.Linear.WHITE.alpha(0.8f);
              Color.Linear teamColor = new Color.Linear(0.9f, 0.2f, 0.1f, 1.0f);

              // Case A: non-modulated sprite must enter PlacingShader's PBR + team-decal + out_MaskColor branch.
              renderGhostAndClear(context, target, renderer, pbrSprite, pbrList, placeColor, teamColor, camera);
              float[] pbrColor = readMaxPixel(target, GL30.GL_COLOR_ATTACHMENT0);
              float[] pbrMask = readMaxPixel(target, GL30.GL_COLOR_ATTACHMENT1);
              assertTrue(
                  pbrColor[0] > 0.01f || pbrColor[1] > 0.01f || pbrColor[2] > 0.01f,
                  "Expected non-zero shaded color from PlacingRenderer PBR branch");
              assertTrue(
                  pbrMask[3] > 0.9f,
                  "Expected PlacingShader out_MaskColor alpha > 0.9 for non-modulated sprite with team decal, got "
                      + pbrMask[3]);
              assertEquals(teamColor.r(), pbrMask[0], 0.02f);
              assertEquals(teamColor.g(), pbrMask[1], 0.02f);
              assertEquals(teamColor.b(), pbrMask[2], 0.02f);

              // Case B: modulated sprite must bypass PBR + team-mask branch and leave out_MaskColor empty.
              renderGhostAndClear(
                  context, target, renderer, modulatedList.getSprite(), modulatedList, placeColor, teamColor, camera);
              float[] modulatedMask = readMaxPixel(target, GL30.GL_COLOR_ATTACHMENT1);
              assertEquals(0.0f, modulatedMask[3], 1e-4f, "Modulated sprite must not write out_MaskColor");
            } finally {
              Resources.clearResources();
              NativeResource.processCleanupTasks();
            }

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "Unexpected GL error in PlacingRendererGlTest");
            return null;
          });
    }
  }

  @Test
  void placingRendererHonorsGltfDoubleSidedAndMaterialAlphaCutoff(@TempDir Path tempDir) throws Exception {
    GeometryBounds bounds = GeometryBounds.load();
    GeometryBounds.ModelBounds quartersBounds = bounds.model("vikings/quarters/built");

    Path doubleSidedGlb = tempDir.resolve("double_sided_mask.glb");
    Path singleSidedGlb = tempDir.resolve("single_sided_mask.glb");
    Files.write(doubleSidedGlb, buildBackfacingMaskQuadGlb(true, 0.85f));
    Files.write(singleSidedGlb, buildBackfacingMaskQuadGlb(false, 0.85f));

    try (OffscreenGlContext gl = OffscreenGlContext.createIfSupported();
        GLRenderContext context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            Resources.clearResources();
            NativeResource.processCleanupTasks();
            OffscreenGlContext.clearGlErrors();

            SpriteFile doubleSidedFile =
                SpriteFile.forUri(
                    doubleSidedGlb.toUri(),
                    GeometryFormat.GLB,
                    false,
                    "vikings/quarters/built",
                    quartersBounds,
                    RenderConfig.NO_MIPMAP_CUTOFF,
                    true,
                    true,
                    false,
                    false,
                    false);
            SpriteFile singleSidedFile =
                SpriteFile.forUri(
                    singleSidedGlb.toUri(),
                    GeometryFormat.GLB,
                    false,
                    "vikings/quarters/built",
                    quartersBounds,
                    RenderConfig.NO_MIPMAP_CUTOFF,
                    true,
                    false,
                    false,
                    false,
                    false);

            try (PlacingRenderer renderer = new PlacingRenderer();
                SpriteList doubleSidedList = new SpriteList(doubleSidedFile);
                SpriteList singleSidedList = new SpriteList(singleSidedFile);
                FBO target = FBO.createSceneFBO(TARGET_SIZE, TARGET_SIZE)) {

              GlobalUniforms uniforms = new GlobalUniforms();
              CameraState camera = new CameraState();
              camera.setCamera(0f, 0f, 20f, -(float) Math.PI / 2f, 0f);
              camera.setView(new Matrix4f().ortho(-10f, 10f, -10f, 10f, -50f, 50f), TARGET_SIZE, TARGET_SIZE);
              uniforms.update(context, camera, 0f, 0f, null, SceneLighting.CANONICAL);

              // Low ghost alpha (0.25f < alphaTestValue 0.45f) must NOT discard opaque base texels!
              Color.Linear lowGhostAlpha = Color.Linear.WHITE.alpha(0.25f);
              Color.Linear teamColor = new Color.Linear(0.2f, 0.5f, 0.9f, 1.0f);

              renderGhostAndClear(
                  context,
                  target,
                  renderer,
                  doubleSidedList.getSprite(),
                  doubleSidedList,
                  lowGhostAlpha,
                  teamColor,
                  camera);
              float[] doubleSidedPixel = readMaxPixel(target, GL30.GL_COLOR_ATTACHMENT0);
              // BlendMode.ALPHA (GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA) over cleared dstAlpha=0 writes 0.25^2 = 0.0625.
              assertEquals(
                  0.0625f,
                  doubleSidedPixel[3],
                  0.015f,
                  "doubleSided glTF ghost must render back-facing triangle even when ghost alpha < alphaTestValue, got "
                      + doubleSidedPixel[3]);
              assertTrue(
                  doubleSidedPixel[0] > 0.01f || doubleSidedPixel[1] > 0.01f || doubleSidedPixel[2] > 0.01f,
                  "Expected non-zero shaded color from doubleSided glTF ghost");

              renderGhostAndClear(
                  context,
                  target,
                  renderer,
                  singleSidedList.getSprite(),
                  singleSidedList,
                  lowGhostAlpha,
                  teamColor,
                  camera);
              float[] singleSidedPixel = readMaxPixel(target, GL30.GL_COLOR_ATTACHMENT0);
              assertEquals(0.0f, singleSidedPixel[3], 1e-4f, "Single-sided glTF ghost must cull back-facing triangles");
            } finally {
              Resources.clearResources();
              NativeResource.processCleanupTasks();
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            return null;
          });
    }
  }

  private static byte[] buildBackfacingMaskQuadGlb(boolean doubleSided, float alphaCutoff) {
    // Clockwise winding when viewed from +Z camera in TT Z-up space: (-4,-4,0), (-4,4,0), (4,4,0)
    // glTF +Z-forward (y_tt, z_tt, x_tt): (-4,0,-4), (4,0,-4), (4,0,4)
    ByteBuffer bin = ByteBuffer.allocate(8 + 36 + 36 + 24).order(ByteOrder.LITTLE_ENDIAN);
    bin.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    float[] pos = {-4f, 0f, -4f, 4f, 0f, -4f, 4f, 0f, 4f};
    for (float v : pos) {
      bin.putFloat(v);
    }
    float[] norm = {0f, -1f, 0f, 0f, -1f, 0f, 0f, -1f, 0f};
    for (float v : norm) {
      bin.putFloat(v);
    }
    float[] uv = {0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f};
    for (float v : uv) {
      bin.putFloat(v);
    }
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "extensionsUsed": ["KHR_materials_emissive_strength"],
          "materials": [{
            "name": "viking_buildings_hi",
            "alphaMode": "MASK",
            "alphaCutoff": %s,
            "doubleSided": %s,
            "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 3.5}},
            "extras": {"oddlabs": {"teamMask": "viking_buildings_hi_team"}}
          }],
          "nodes": [{"name": "test_ghost", "mesh": 0}],
          "meshes": [{
            "primitives": [{"attributes": {"POSITION": 1, "NORMAL": 2, "TEXCOORD_0": 3}, "indices": 0, "material": 0}]
          }],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36},
            {"buffer": 0, "byteOffset": 44, "byteLength": 36},
            {"buffer": 0, "byteOffset": 80, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC2"}
          ],
          "buffers": [{"byteLength": 104}]
        }
        """
            .formatted(alphaCutoff, doubleSided);
    byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
    int pad = (4 - (jsonBytes.length % 4)) % 4;
    int jsonLen = jsonBytes.length + pad;
    byte[] binBytes = bin.array();
    ByteBuffer glb = ByteBuffer.allocate(12 + 8 + jsonLen + 8 + binBytes.length).order(ByteOrder.LITTLE_ENDIAN);
    glb.putInt(0x46546C67).putInt(2).putInt(glb.capacity());
    glb.putInt(jsonLen).putInt(0x4E4F534A).put(jsonBytes);
    for (int i = 0; i < pad; i++) {
      glb.put((byte) ' ');
    }
    glb.putInt(binBytes.length).putInt(0x004E4942).put(binBytes);
    return glb.array();
  }

  @Test
  void measuresPackagedPbrAndGuiAssetVramAndDecodeLatency() {
    try (OffscreenGlContext gl = OffscreenGlContext.createIfSupported();
        GLRenderContext context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            OffscreenGlContext.clearGlErrors();

            int baselineVram = Texture.globalSize();

            // 1. Sample model + team decal sheet (native_chieftain + viking_warrior_iron_team).
            long modelStart = System.nanoTime();
            List<TextureFile> modelFiles =
                List.of(
                    TextureFile.forModel(
                        "/textures/models/native_chieftain",
                        TextureFile.Format.RGB,
                        false,
                        RenderConfig.NO_MIPMAP_CUTOFF,
                        false,
                        false),
                    TextureFile.forModel(
                        "/textures/models/viking_warrior_iron_team",
                        TextureFile.Format.RGB,
                        false,
                        RenderConfig.NO_MIPMAP_CUTOFF,
                        false,
                        true));
            int modelBytes = loadMeasureAndClose(modelFiles, "native_chieftain set", modelStart);
            assertTrue(modelBytes > 0);
            assertEquals(baselineVram, Texture.globalSize(), "VRAM leaked after closing sample model textures");

            // 2. Measure all 10 lossless GUI PNG sheets.
            long totalGuiNanos = 0L;
            int totalGuiBytes = 0;
            for (String path : GUI_PNG_PATHS) {
              long start = System.nanoTime();
              TextureFile file = TextureFile.forUI(path);
              try (Texture tex = new Texture(file)) {
                long elapsedNanos = System.nanoTime() - start;
                int bytes = Texture.globalSize() - baselineVram;
                totalGuiNanos += elapsedNanos;
                totalGuiBytes += bytes;
                System.out.printf(
                    Locale.ROOT,
                    "TELEMETRY GUI %s: %dx%d, %.2f MiB, %.1f ms%n",
                    path,
                    tex.getWidth(),
                    tex.getHeight(),
                    bytes / (1024.0 * 1024.0),
                    elapsedNanos / 1_000_000.0);
              }
              NativeResource.processCleanupTasks();
              assertEquals(baselineVram, Texture.globalSize(), "VRAM leaked after closing " + path);
            }
            System.out.printf(
                Locale.ROOT,
                "TELEMETRY GUI TOTAL (%d sheets): %.2f MiB, %.1f ms%n",
                GUI_PNG_PATHS.size(),
                totalGuiBytes / (1024.0 * 1024.0),
                totalGuiNanos / 1_000_000.0);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "Unexpected GL error loading packaged assets");
            return null;
          });
    }
  }

  private static int loadMeasureAndClose(List<TextureFile> files, String label, long startNanos) {
    int before = Texture.globalSize();
    Texture[] loaded = new Texture[files.size()];
    try {
      for (int i = 0; i < files.size(); i++) {
        loaded[i] = new Texture(files.get(i));
      }
      int bytes = Texture.globalSize() - before;
      long elapsedNanos = System.nanoTime() - startNanos;
      System.out.printf(
          Locale.ROOT,
          "TELEMETRY %s: %.2f MiB, %.1f ms%n",
          label,
          bytes / (1024.0 * 1024.0),
          elapsedNanos / 1_000_000.0);
      return bytes;
    } finally {
      for (Texture t : loaded) {
        if (t != null) {
          t.close();
        }
      }
      NativeResource.processCleanupTasks();
    }
  }

  private static void renderGhostAndClear(
      RenderContext context,
      FBO target,
      PlacingRenderer renderer,
      Sprite sprite,
      SpriteList spriteList,
      Color.Linear placeColor,
      Color.Linear teamColor,
      CameraState camera) {
    target.bind();
    context.setViewport(0, 0, TARGET_SIZE, TARGET_SIZE);
    context.setDrawBuffers(true);
    context.setColorMask(true, true, true, true);
    context.setDepthMask(true);
    context.clearColor(0f, 0f, 0f, 0f);
    context.clear(true, true);
    renderer.renderGhost(context, sprite, spriteList, placeColor, teamColor, camera.getModelView());
    target.unbind();
  }

  private static float[] readMaxPixel(FBO fbo, int attachment) {
    fbo.bind();
    GL11.glReadBuffer(attachment);
    FloatBuffer pixels = BufferUtils.createFloatBuffer(TARGET_SIZE * TARGET_SIZE * 4);
    GL11.glReadPixels(0, 0, TARGET_SIZE, TARGET_SIZE, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
    fbo.unbind();

    float bestAlpha = -1f;
    float[] best = new float[4];
    for (int i = 0; i < TARGET_SIZE * TARGET_SIZE; i++) {
      int base = i * 4;
      float r = pixels.get(base);
      float g = pixels.get(base + 1);
      float b = pixels.get(base + 2);
      float a = pixels.get(base + 3);
      if (a > bestAlpha) {
        bestAlpha = a;
        best[0] = r;
        best[1] = g;
        best[2] = b;
        best[3] = a;
      }
    }
    return best;
  }
}
