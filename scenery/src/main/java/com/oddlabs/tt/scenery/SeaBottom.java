package com.oddlabs.tt.scenery;

import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.DebugFlags;
import com.oddlabs.tt.engine.render.SubSceneRenderer;
import com.oddlabs.tt.engine.render.Texture;
import com.oddlabs.tt.engine.render.state.BlendMode;
import com.oddlabs.tt.engine.render.state.CullMode;
import com.oddlabs.tt.engine.render.state.DepthMode;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.render.state.ScenePassContext;
import com.oddlabs.tt.engine.vbo.ShortVBO;
import com.oddlabs.tt.engine.vbo.VBO;
import com.oddlabs.tt.engine.vbo.VertexArray;
import com.oddlabs.util.Color;
import java.util.Map;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/// Renders the ocean floor scenery surrounding the island using concentric rings.
public final class SeaBottom implements SubSceneRenderer, AutoCloseable {

  public static final Map<Terrain, Color.Linear> SEA_BOTTOM_COLOR =
      Map.of(Terrain.NATIVE, new Color.Standard(0xFF_73_40_99).linear(), Terrain.VIKING, Color.Linear.BLACK);

  // Absorbs maximum Gerstner horizontal wave displacement (< 0.25 m) at the 1.5 * worldSize opaque transition.
  static final float WAVE_DISPLACEMENT_MARGIN = 1.0f;

  private final SeaBottomShader seaBottomShader = new SeaBottomShader();
  private final VertexArray seaBottomVAO;
  private final ConcentricRingMesh ringMesh;
  private final Texture detail;
  private final Texture detailNormal;
  private final Color.Linear seaBottomColor;

  public SeaBottom(Terrain terrain, Texture detail, Texture detailNormal, ConcentricRingMesh ringMesh) {
    this.detail = detail;
    this.detailNormal = detailNormal;
    this.seaBottomColor = SEA_BOTTOM_COLOR.get(terrain);
    this.ringMesh = ringMesh;

    this.seaBottomVAO = new VertexArray();
    seaBottomVAO.bind();
    ringMesh.bottomVertices().bind();
    GL20.glEnableVertexAttribArray(0); // Position
    GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0);
    seaBottomVAO.unbind();
  }

  /// Selects the prefix of concentric ring indices to draw based on water visibility and vertical parallax between the
  /// water plane ({@code z = seaLevel}) and ocean floor ({@code z = 0}).
  static int selectIndexCount(
      boolean drawWater, ConcentricRingMesh.BandBounds bounds, float camX, float camY, float camZ) {
    if (!drawWater) {
      return bounds.totalIndexCount();
    }
    float heightAboveWater = camZ - bounds.seaLevelMeters();
    if (!(heightAboveWater > 0f)) {
      return bounds.totalIndexCount();
    }
    float halfWorld = bounds.metersPerWorld() * 0.5f;
    float camRadius = (float) Math.hypot(camX - halfWorld, camY - halfWorld);
    float opaqueRadius =
        ConcentricRingMesh.OPAQUE_RADIUS_WORLD_SCALE * bounds.metersPerWorld() + WAVE_DISPLACEMENT_MARGIN;
    float parallaxFactor = Math.max(0f, bounds.seaLevelMeters()) / heightAboveWater;
    float requiredRadius = opaqueRadius + (opaqueRadius + camRadius) * parallaxFactor;
    return bounds.indexCountForRadius(requiredRadius);
  }

  @Override
  public void render(ScenePassContext pass) {
    RenderContext context = pass.renderContext();
    CameraState camera = pass.camera();
    Matrix4fc modelView = pass.modelView();
    try (var _ = seaBottomShader.use();
        var _ = context.withBlendMode(BlendMode.NONE);
        var _ = context.withDepthMode(DepthMode.READ_WRITE);
        var _ = context.withCullMode(CullMode.BACK)) {

      seaBottomShader.setUniform(seaBottomShader.locModelViewMatrix, modelView);
      seaBottomShader.setUniform(seaBottomShader.locBaseColor, seaBottomColor);

      if (DebugFlags.draw_detail && !pass.inNoDetailMode()) {
        context.setTexture(1, detail);
        seaBottomShader.setUniform(seaBottomShader.locTexture1, 1);
        context.setTexture(2, detailNormal);
        seaBottomShader.setUniform(seaBottomShader.locTextureNormal, 2);
        seaBottomShader.setUniform(seaBottomShader.locDetailScale, LandscapeRenderer.DETAIL_REPEAT_RATE);
      } else {
        seaBottomShader.setUniform(seaBottomShader.locDetailScale, 0f);
      }

      seaBottomVAO.bind();
      ShortVBO indices = ringMesh.indices();
      int indexCount =
          selectIndexCount(
              DebugFlags.draw_water,
              ringMesh.bandBounds(),
              camera.getCurrentX(),
              camera.getCurrentY(),
              camera.getCurrentZ());
      indices.drawElements(GL11.GL_TRIANGLES, indexCount, 0);
      seaBottomVAO.unbind();

      context.setActiveTexture(0);
    } finally {
      VBO.releaseIndexVBO();
    }
  }

  @Override
  public void close() {
    seaBottomShader.close();
    seaBottomVAO.close();
  }
}
