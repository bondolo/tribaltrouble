package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.NativeResource;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.FBO;
import com.oddlabs.tt.engine.render.InstancedSpriteRenderer;
import com.oddlabs.tt.engine.render.OffscreenGlContext;
import com.oddlabs.tt.engine.render.RenderConfig;
import com.oddlabs.tt.engine.render.Sprite;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.state.GLRenderContext;
import com.oddlabs.tt.engine.render.state.GlobalUniforms;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.render.state.SceneLighting;
import com.oddlabs.tt.engine.resource.Resources;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.util.Color;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/// Offscreen OpenGL 4.1 Core test verifying packaged glTF emissive map resolution and strength loading.
@NullMarked
final class EmissiveSpriteGlTest {

  @Test
  void loadsAndRendersPackagedNativeChieftainEmissiveMap() throws Exception {
    var bounds = GeometryBounds.load();

    try (var gl = OffscreenGlContext.createIfSupported();
        var context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            Resources.clearResources();
            NativeResource.processCleanupTasks();
            OffscreenGlContext.clearGlErrors();

            var nativeFile =
                new SpriteFile(
                    "natives/chieftain", bounds.model("natives/chieftain"), RenderConfig.NO_MIPMAP_CUTOFF, true, false);
            var vikingFile =
                new SpriteFile(
                    "vikings/chieftain", bounds.model("vikings/chieftain"), RenderConfig.NO_MIPMAP_CUTOFF, true, false);

            try (var nativeList = new SpriteList(nativeFile);
                var vikingList = new SpriteList(vikingFile);
                var renderer = new InstancedSpriteRenderer();
                var fbo = FBO.createSceneFBO(32, 32)) {
              var nativeSprite = nativeList.getSprite();
              assertTrue(nativeSprite.hasEmissiveMap(0), "Expected natives/chieftain to resolve an emissive map");
              assertNotNull(nativeSprite.textures[0][Sprite.TEXTURE_EMISSIVE]);
              assertEquals(4.0f, nativeSprite.getEmissiveStrength(0), 1e-6f);

              var vikingSprite = vikingList.getSprite();
              assertFalse(vikingSprite.hasEmissiveMap(0), "Expected vikings/chieftain to have no emissive map");
              assertEquals(1.0f, vikingSprite.getEmissiveStrength(0), 1e-6f);

              var uniforms = new GlobalUniforms();
              var camera = new CameraState();
              camera.setCamera(0f, -6f, 2f, 0f, 0f);
              camera.setView(new Matrix4f().ortho(-4f, 4f, -4f, 4f, -10f, 10f), 32, 32);

              fbo.bind();
              context.setViewport(0, 0, 32, 32);
              uniforms.update(context, camera, 0f, 0f, null, SceneLighting.CANONICAL);
              var batch =
                  renderer.getBatch(
                      nativeList,
                      nativeSprite.textures[0][Sprite.TEXTURE_NORMAL],
                      nativeSprite.textures[0][Sprite.TEXTURE_TEAM],
                      nativeSprite.textures[0][Sprite.TEXTURE_BUMP],
                      false,
                      false,
                      true,
                      true);
              batch.addInstance(new Matrix4f(), Color.Linear.WHITE, Color.Linear.WHITE);
              renderer.renderAll(context, camera);
              fbo.unbind();

              assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
              Resources.clearResources();
              NativeResource.processCleanupTasks();
            }
            return null;
          });
    }
  }
}
