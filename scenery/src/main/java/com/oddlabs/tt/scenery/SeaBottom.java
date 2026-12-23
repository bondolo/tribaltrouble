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
import com.oddlabs.tt.engine.vbo.VertexArray;
import com.oddlabs.util.Color;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/// Renders the ocean floor scenery surrounding the island using concentric rings.
public final class SeaBottom implements SubSceneRenderer, AutoCloseable {

  private static final Color.Standard NATIVE_SEA_BOTTOM_SRGB = new Color.Standard(0xFF_73_40_99);

  static Color.Standard seaBottomColor(Terrain terrain) {
    return switch (terrain) {
      case NATIVE -> NATIVE_SEA_BOTTOM_SRGB;
      case VIKING -> Color.Standard.BLACK;
    };
  }

  // Absorbs maximum Gerstner horizontal wave displacement (< 0.25 m) at the 1.5 * worldSize opaque transition.
  static final float WAVE_DISPLACEMENT_MARGIN = 1.0f;

  private final SeaBottomShader seaBottomShader = new SeaBottomShader();
  private final VertexArray seaBottomVAO;
  private final ConcentricRingMesh ringMesh;
  private final Texture detail;
  private final Texture detailNormal;

  public SeaBottom(Terrain terrain, Texture detail, Texture detailNormal, ConcentricRingMesh ringMesh) {
    this.detail = detail;
    this.detailNormal = detailNormal;
    this.ringMesh = ringMesh;

    Color.Standard baseSrgb = seaBottomColor(terrain);
    Color.Linear baseLinear = baseSrgb.linear();
    try (var _ = seaBottomShader.use()) {
      seaBottomShader.setUniform(seaBottomShader.locBaseColorSrgb, baseSrgb.r(), baseSrgb.g(), baseSrgb.b());
      seaBottomShader.setUniform(seaBottomShader.locBaseColorLinear, baseLinear.r(), baseLinear.g(), baseLinear.b());
      seaBottomShader.setUniform(seaBottomShader.locWorldSize, (float) ringMesh.bandBounds().metersPerWorld());
    }

    this.seaBottomVAO = new VertexArray();
    seaBottomVAO.bind();
    ringMesh.bottomVertices().bind();
    GL20.glEnableVertexAttribArray(0); // Position
    GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0);
    ringMesh.indices().bind();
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

      boolean drawDetail = DebugFlags.draw_detail && !pass.inNoDetailMode();
      if (drawDetail) {
        context.setTexture(SeaBottomShader.UNIT_DETAIL, detail);
        context.setTexture(SeaBottomShader.UNIT_DETAIL_NORMAL, detailNormal);
        seaBottomShader.setUniform(seaBottomShader.locDetailScale, LandscapeRenderer.DETAIL_REPEAT_RATE);
      } else {
        seaBottomShader.setUniform(seaBottomShader.locDetailScale, 0f);
      }

      seaBottomVAO.bind();
      int indexCount =
          selectIndexCount(
              DebugFlags.draw_water,
              ringMesh.bandBounds(),
              camera.getCurrentX(),
              camera.getCurrentY(),
              camera.getCurrentZ());
      GL11.glDrawElements(GL11.GL_TRIANGLES, indexCount, GL11.GL_UNSIGNED_SHORT, 0L);
      seaBottomVAO.unbind();

      if (drawDetail) {
        context.setActiveTexture(0);
      }
    }
  }

  @Override
  public void close() {
    seaBottomShader.close();
    seaBottomVAO.close();
  }
}
