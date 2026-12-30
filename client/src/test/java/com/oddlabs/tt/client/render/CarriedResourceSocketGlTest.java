package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.resource.NativeResource;
import com.oddlabs.tt.engine.render.ModelState;
import com.oddlabs.tt.engine.render.OffscreenGlContext;
import com.oddlabs.tt.engine.render.RenderConfig;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.VisualPattern;
import com.oddlabs.tt.engine.render.state.GLRenderContext;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.resource.Resources;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.util.Color;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/// Offscreen GL test verifying {@link CarriedResourceAccessory} attaches via live Peon `socket_carry_resource` nodes.
@NullMarked
final class CarriedResourceSocketGlTest {

  @Test
  void carriedResourceAccessoryMatchesLivePeonCarrySocketTransform() throws Exception {
    var bounds = GeometryBounds.load();
    var world = TestWorlds.flatTwoPlayer(64, GameSpeed.NORMAL);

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

            try {
              for (int playerIdx : List.of(0, 1)) {
                var player = world.getPlayers().get(playerIdx);
                var modelId = playerIdx == 0 ? "vikings/peon" : "natives/peon";
                var peon =
                    new Unit(
                        player,
                        UnitGrid.coordinateFromGrid(12 + playerIdx * 2),
                        UnitGrid.coordinateFromGrid(12),
                        null,
                        player.getTribeInfo().getUnitTemplate(UnitType.PEON));
                var accessory = new CarriedResourceAccessory(peon, Map.of());
                var peonFile =
                    new SpriteFile(modelId, bounds.model(modelId), RenderConfig.NO_MIPMAP_CUTOFF, true, false);

                try (var peonList = new SpriteList(peonFile)) {
                  int runIdx = peonList.resolveAnimationIndex(UnitAnimation.MOVING.clipName(), 0);
                  var expected = new Matrix4f();
                  assertTrue(
                      peonList.getSocketTransform(
                          CarriedResourceAccessory.SOCKET_CARRY_RESOURCE, runIdx, 0.5f, expected),
                      "Missing socket_carry_resource on " + modelId);

                  ModelState<Unit> parentState =
                      new ModelState<>() {
                        @Override
                        public Matrix4f getTransform(Matrix4f dest) {
                          return dest.identity();
                        }

                        @Override
                        public Unit getModel() {
                          return peon;
                        }

                        @Override
                        public SpriteList getSpriteList() {
                          return peonList;
                        }

                        @Override
                        public int getAnimation() {
                          return runIdx;
                        }

                        @Override
                        public String getAnimationName() {
                          return UnitAnimation.MOVING.clipName();
                        }

                        @Override
                        public float getAnimationTicks() {
                          return 0.5f;
                        }

                        @Override
                        public Color getTeamColor() {
                          return Color.Linear.WHITE;
                        }

                        @Override
                        public Color getSelectionColor() {
                          return Color.Linear.TRANSPARENT;
                        }

                        @Override
                        public Color getColor() {
                          return Color.Linear.WHITE;
                        }

                        @Override
                        public VisualPattern getPattern() {
                          return VisualPattern.NONE;
                        }

                        @Override
                        public float getNoDetailSize() {
                          return 0f;
                        }
                      };

                  var actual = new Matrix4f().identity();
                  accessory.getRelativeTransform(actual, parentState);
                  assertFalse(actual.equals(new Matrix4f().identity(), 1e-4f), "Expected non-identity socket matrix");
                  assertTrue(actual.equals(expected, 1e-5f), "Accessory transform must match socket_carry_resource");
                }
              }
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
