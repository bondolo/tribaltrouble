package com.oddlabs.tt.engine.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.gltf.GltfMaterialSpec;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.resource.NativeResource;
import com.oddlabs.tt.engine.render.state.GLRenderContext;
import com.oddlabs.tt.engine.render.state.GlobalUniforms;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.engine.render.state.SceneLighting;
import com.oddlabs.tt.engine.resource.Resources;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.tt.engine.resource.TextureFile;
import com.oddlabs.util.Color;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/// Offscreen OpenGL 4.1 Core integration test verifying static and skeletal `.glb` upload, native TRS scene-graph
/// socket evaluation, material-driven render state, name-based clip resolution, and instanced rendering.
@NullMarked
final class GltfSpriteLoadingGlTest {

  private static byte[] packGlb(String json, byte[] bin) {
    byte[] jsonRaw = json.getBytes(StandardCharsets.UTF_8);
    int jsonPad = (4 - (jsonRaw.length % 4)) % 4;
    int binPad = (4 - (bin.length % 4)) % 4;
    int jsonLen = jsonRaw.length + jsonPad;
    int binLen = bin.length + binPad;
    ByteBuffer buf = ByteBuffer.allocate(12 + 8 + jsonLen + 8 + binLen).order(ByteOrder.LITTLE_ENDIAN);
    buf.putInt(0x46546C67).putInt(2).putInt(buf.capacity());
    buf.putInt(jsonLen).putInt(0x4E4F534A).put(jsonRaw);
    for (int i = 0; i < jsonPad; i++) {
      buf.put((byte) ' ');
    }
    buf.putInt(binLen).putInt(0x004E4942).put(bin);
    for (int i = 0; i < binPad; i++) {
      buf.put((byte) 0);
    }
    return buf.array();
  }

  private static byte[] buildStaticGlbWithSocket() {
    ByteBuffer bin = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN);
    bin.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    float[] posAndUv = {-1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 2.0f, 0.0f, 0.0f, 1.0f, 1.0f, 1.0f, 0.5f, 0.0f};
    for (float v : posAndUv) {
      bin.putFloat(v);
    }
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [
            {
              "alphaMode": "OPAQUE",
              "doubleSided": true,
              "extras": {"oddlabs": {"generator": "Rock"}}
            }
          ],
          "nodes": [
            {"name": "rock_mesh", "mesh": 0},
            {"name": "socket_chimney", "translation": [-2.5, 4.0, 1.5]}
          ],
          "meshes": [
            {"primitives": [{"attributes": {"POSITION": 1, "TEXCOORD_0": 2}, "indices": 0, "material": 0}]}
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36},
            {"buffer": 0, "byteOffset": 44, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC2"}
          ],
          "buffers": [{"byteLength": 68}]
        }
        """;
    return packGlb(json, bin.array());
  }

  private static byte[] buildSkeletalGlbWithSocketsAndShuffledClips() {
    ByteBuffer bin = ByteBuffer.allocate(248).order(ByteOrder.LITTLE_ENDIAN);
    // 0: indices (6B + 2B pad)
    bin.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    // 8: positions (36B)
    float[] pos = {-1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.5f, 0.0f};
    for (float v : pos) {
      bin.putFloat(v);
    }
    // 44: UVs (24B)
    float[] uv = {0.0f, 1.0f, 1.0f, 1.0f, 0.5f, 0.0f};
    for (float v : uv) {
      bin.putFloat(v);
    }
    // 68: JOINTS_0 (12B)
    for (int i = 0; i < 3; i++) {
      bin.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0);
    }
    // 80: WEIGHTS_0 (48B)
    for (int i = 0; i < 3; i++) {
      bin.putFloat(1.0f).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    }
    // 128: IBM (64B)
    float[] ibm = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    for (float v : ibm) {
      bin.putFloat(v);
    }
    // 192: times [0.0f, 1.0f] (8B)
    bin.putFloat(0.0f).putFloat(1.0f);
    // 200: attack glTF translations [(0,0,0), (0, 1, 5)] -> TT Z-up [(0,0,0), (5, 0, 1)] (24B)
    bin.putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    bin.putFloat(0.0f).putFloat(1.0f).putFloat(5.0f);
    // 224: idle glTF translations [(0,0,0), (4, 3, 2)] -> TT Z-up [(0,0,0), (2, 4, 3)] (24B)
    bin.putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    bin.putFloat(4.0f).putFloat(3.0f).putFloat(2.0f);

    String json =
        """
        {
          "asset": {"version": "2.0"},
          "extensionsUsed": ["KHR_materials_emissive_strength"],
          "materials": [
            {
              "alphaMode": "MASK",
              "alphaCutoff": 0.5,
              "doubleSided": false,
              "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 2.5}},
              "extras": {"oddlabs": {"generator": "Iron"}}
            }
          ],
          "nodes": [
            {"name": "unit_mesh", "mesh": 0, "skin": 0},
            {"name": "Prop1", "children": [2]},
            {"name": "socket_weapon_carry", "translation": [0.0, 0.5, 1.0]}
          ],
          "skins": [{"joints": [1], "skeleton": 1, "inverseBindMatrices": 5}],
          "meshes": [
            {
              "primitives": [
                {
                  "attributes": {"POSITION": 1, "TEXCOORD_0": 2, "JOINTS_0": 3, "WEIGHTS_0": 4},
                  "indices": 0,
                  "material": 0
                }
              ]
            }
          ],
          "animations": [
            {
              "name": "attack",
              "channels": [{"sampler": 0, "target": {"node": 1, "path": "translation"}}],
              "samplers": [{"input": 6, "output": 7, "interpolation": "LINEAR"}],
              "extras": {"oddlabs": {"loop": false, "worldUnitsPerCycle": 1.0}}
            },
            {
              "name": "idle",
              "channels": [{"sampler": 0, "target": {"node": 1, "path": "translation"}}],
              "samplers": [{"input": 6, "output": 8, "interpolation": "LINEAR"}],
              "extras": {"oddlabs": {"loop": false, "worldUnitsPerCycle": 2.0}}
            }
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36},
            {"buffer": 0, "byteOffset": 44, "byteLength": 24},
            {"buffer": 0, "byteOffset": 68, "byteLength": 12},
            {"buffer": 0, "byteOffset": 80, "byteLength": 48},
            {"buffer": 0, "byteOffset": 128, "byteLength": 64},
            {"buffer": 0, "byteOffset": 192, "byteLength": 8},
            {"buffer": 0, "byteOffset": 200, "byteLength": 24},
            {"buffer": 0, "byteOffset": 224, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC2"},
            {"bufferView": 3, "componentType": 5121, "count": 3, "type": "VEC4"},
            {"bufferView": 4, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 5, "componentType": 5126, "count": 1, "type": "MAT4"},
            {"bufferView": 6, "componentType": 5126, "count": 2, "type": "SCALAR"},
            {"bufferView": 7, "componentType": 5126, "count": 2, "type": "VEC3"},
            {"bufferView": 8, "componentType": 5126, "count": 2, "type": "VEC3"}
          ],
          "buffers": [{"byteLength": 248}]
        }
        """;
    return packGlb(json, bin.array());
  }

  @Test
  void uploadsAndRendersStaticAndSkeletalGlbSprites(@TempDir Path tempDir) throws IOException {
    try (OffscreenGlContext gl = OffscreenGlContext.createIfSupported();
        GLRenderContext context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            OffscreenGlContext.clearGlErrors();

            Path staticGlb = tempDir.resolve("rock.glb");
            Path skelGlb = tempDir.resolve("warrior.glb");
            Files.write(staticGlb, buildStaticGlbWithSocket());
            Files.write(skelGlb, buildSkeletalGlbWithSocketsAndShuffledClips());

            FixedBounds box = new FixedBounds(-5.0f, 5.0f, -5.0f, 5.0f, 0.0f, 5.0f);
            GeometryBounds.ModelBounds modelBounds = new GeometryBounds.ModelBounds(box);

            SpriteFile staticFile =
                SpriteFile.forUri(
                    staticGlb.toUri(), "misc/rock_1", modelBounds, RenderConfig.NO_MIPMAP_CUTOFF, true, false, false);
            SpriteFile skelFile =
                SpriteFile.forUri(
                    skelGlb.toUri(), "vikings/warrior", modelBounds, RenderConfig.NO_MIPMAP_CUTOFF, true, false, false);

            try (SpriteList staticList = new SpriteList(staticFile);
                SpriteList skelList = new SpriteList(skelFile);
                InstancedSpriteRenderer renderer = new InstancedSpriteRenderer();
                FBO fbo = FBO.createSceneFBO(64, 64)) {
              assertFalse(staticList.isSkeletal());
              assertTrue(staticList.getAnimationNames().isEmpty());
              assertFalse(staticList.getSprite().isCulled(0));
              assertEquals(0.0f, staticList.getSprite().getAlphaTestValue(), 1e-6f);
              assertEquals(1.0f, staticList.getSprite().getEmissiveStrength(0), 1e-6f);
              assertTrue(staticList.hasSocket("socket_chimney"));
              Matrix4f staticSock = new Matrix4f();
              assertTrue(staticList.getSocketTransform("socket_chimney", 0, 0.0f, staticSock));
              assertEquals(1.5f, staticSock.m30(), 1e-5f);
              assertEquals(-2.5f, staticSock.m31(), 1e-5f);
              assertEquals(4.0f, staticSock.m32(), 1e-5f);

              assertTrue(skelList.isSkeletal());
              assertEquals(List.of("attack", "idle"), skelList.getAnimationNames());
              assertEquals(1, skelList.resolveAnimationIndex("idle", 0));
              assertEquals(0, skelList.resolveAnimationIndex("attack", 4));
              assertTrue(skelList.getSprite().isCulled(0));
              assertFalse(skelList.getSprite().isAlphaBlended(0));
              assertEquals(0.1f, skelList.getSprite().getAlphaTestValue(0), 1e-6f);
              assertEquals(2.5f, skelList.getSprite().getEmissiveStrength(0), 1e-6f);

              int idleIdx = skelList.resolveAnimationIndex("idle", 0);
              Matrix4f propEnd = new Matrix4f();
              // wpc=2.0 -> animTicks=2.0 reaches final clamped frame (2, 4, 3)
              assertTrue(skelList.getSocketTransform("Prop1", idleIdx, 2.0f, propEnd));
              assertEquals(2.0f, propEnd.m30(), 1e-5f);
              assertEquals(4.0f, propEnd.m31(), 1e-5f);
              assertEquals(3.0f, propEnd.m32(), 1e-5f);

              // Child socket_weapon_carry inherits Prop1 (2, 4, 3) + local (1.0, 0.0, 0.5) = (3.0, 4.0, 3.5)
              Matrix4f carryEnd = new Matrix4f();
              assertTrue(skelList.getSocketTransform("socket_weapon_carry", idleIdx, 2.0f, carryEnd));
              assertEquals(3.0f, carryEnd.m30(), 1e-5f);
              assertEquals(4.0f, carryEnd.m31(), 1e-5f);
              assertEquals(3.5f, carryEnd.m32(), 1e-5f);

              GlobalUniforms uniforms = new GlobalUniforms();
              CameraState camera = new CameraState();
              camera.setCamera(0.0f, -6.0f, 1.0f, 0.0f, 0.0f);
              camera.setView(new Matrix4f().identity(), 64, 64);

              fbo.bind();
              context.setViewport(0, 0, 64, 64);
              uniforms.update(context, camera, 0.0f, 0.0f, null, SceneLighting.CANONICAL);

              Sprite staticSprite = staticList.getSprite();
              Sprite skelSprite = skelList.getSprite();
              renderer.add(
                  staticList,
                  0,
                  0.0f,
                  staticSprite.textures[0][Sprite.TEXTURE_NORMAL],
                  null,
                  staticSprite.textures[0][Sprite.TEXTURE_BUMP],
                  false,
                  false,
                  true,
                  true,
                  new Matrix4f(),
                  Color.Linear.WHITE,
                  Color.Linear.WHITE);
              renderer.add(
                  skelList,
                  idleIdx,
                  1.0f,
                  skelSprite.textures[0][Sprite.TEXTURE_NORMAL],
                  null,
                  skelSprite.textures[0][Sprite.TEXTURE_BUMP],
                  false,
                  false,
                  true,
                  true,
                  new Matrix4f(),
                  Color.Linear.WHITE,
                  Color.Linear.WHITE);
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

  private static byte[] buildSixtyJointGlb() {
    int jointCount = 60;
    ByteBuffer binBuf = ByteBuffer.allocate(256 + jointCount * 64 + 64).order(ByteOrder.LITTLE_ENDIAN);
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    int posOff = binBuf.position();
    float[] pos = {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f};
    for (float v : pos) binBuf.putFloat(v);
    int uvOff = binBuf.position();
    float[] uvs = {0f, 0f, 1f, 0f, 0f, 1f};
    for (float v : uvs) binBuf.putFloat(v);
    int jointsOff = binBuf.position();
    for (int i = 0; i < 3; i++) {
      binBuf.put((byte) (jointCount - 1)).put((byte) 0).put((byte) 0).put((byte) 0);
    }
    int weightsOff = binBuf.position();
    for (int i = 0; i < 3; i++) {
      binBuf.putFloat(1f).putFloat(0f).putFloat(0f).putFloat(0f);
    }
    int ibmOff = binBuf.position();
    for (int j = 0; j < jointCount; j++) {
      binBuf
          .putFloat(1f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(1f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(1f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(0f)
          .putFloat(1f);
    }
    int timesOff = binBuf.position();
    binBuf.putFloat(0f).putFloat(1f);
    int transOff = binBuf.position();
    binBuf.putFloat(0f).putFloat(0f).putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f);

    byte[] bin = new byte[binBuf.position()];
    binBuf.flip();
    binBuf.get(bin);

    StringBuilder nodesJson = new StringBuilder("[{\"name\":\"mesh_node\",\"mesh\":0,\"skin\":0}");
    StringBuilder jointsArr = new StringBuilder("[");
    for (int j = 0; j < jointCount; j++) {
      nodesJson.append(",{\"name\":\"j").append(j).append("\"}");
      if (j > 0) jointsArr.append(',');
      jointsArr.append(j + 1);
    }
    nodesJson.append(']');
    jointsArr.append(']');

    String json =
        """
        {
          "asset": {"version": "2.0"},
          "extensionsUsed": ["KHR_materials_variants", "KHR_materials_emissive_strength"],
          "extensions": {
            "KHR_materials_variants": {
              "variants": [{"name": "opaque_single"}, {"name": "mask_double"}]
            }
          },
          "materials": [
            {
              "name": "v0",
              "alphaMode": "OPAQUE",
              "doubleSided": false,
              "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 1.0}},
              "extras": {"oddlabs": {"generator": "Rock"}}
            },
            {
              "name": "v1",
              "alphaMode": "MASK",
              "alphaCutoff": 0.7,
              "doubleSided": true,
              "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 3.5}},
              "extras": {"oddlabs": {"generator": "Iron"}}
            }
          ],
          "nodes": %s,
          "skins": [{"joints": %s, "inverseBindMatrices": 5}],
          "meshes": [
            {
              "primitives": [
                {
                  "attributes": {"POSITION": 1, "TEXCOORD_0": 2, "JOINTS_0": 3, "WEIGHTS_0": 4},
                  "indices": 0,
                  "material": 0,
                  "extensions": {
                    "KHR_materials_variants": {
                      "mappings": [
                        {"material": 0, "variants": [0]},
                        {"material": 1, "variants": [1]}
                      ]
                    }
                  }
                }
              ]
            }
          ],
          "animations": [
            {
              "name": "idle",
              "channels": [{"sampler": 0, "target": {"node": %d, "path": "translation"}}],
              "samplers": [{"input": 6, "output": 7, "interpolation": "LINEAR"}],
              "extras": {"oddlabs": {"loop": true, "worldUnitsPerCycle": 1.0}}
            }
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": %d, "byteLength": 36},
            {"buffer": 0, "byteOffset": %d, "byteLength": 24},
            {"buffer": 0, "byteOffset": %d, "byteLength": 12},
            {"buffer": 0, "byteOffset": %d, "byteLength": 48},
            {"buffer": 0, "byteOffset": %d, "byteLength": %d},
            {"buffer": 0, "byteOffset": %d, "byteLength": 8},
            {"buffer": 0, "byteOffset": %d, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC2"},
            {"bufferView": 3, "componentType": 5121, "count": 3, "type": "VEC4"},
            {"bufferView": 4, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 5, "componentType": 5126, "count": %d, "type": "MAT4"},
            {"bufferView": 6, "componentType": 5126, "count": 2, "type": "SCALAR"},
            {"bufferView": 7, "componentType": 5126, "count": 2, "type": "VEC3"}
          ],
          "buffers": [{"byteLength": %d}]
        }
        """
            .formatted(
                nodesJson,
                jointsArr,
                jointCount,
                posOff,
                uvOff,
                jointsOff,
                weightsOff,
                ibmOff,
                jointCount * 64,
                timesOff,
                transOff,
                jointCount,
                bin.length);
    return packGlb(json, bin);
  }

  @Test
  void rendersSixtyJointRigAndPerVariantScalarMaterialStates(@TempDir Path tempDir) throws Exception {
    Path rigGlb = tempDir.resolve("rig60.glb");
    Files.write(rigGlb, buildSixtyJointGlb());
    GeometryBounds.ModelBounds bounds = new GeometryBounds.ModelBounds(new FixedBounds(-2f, 2f, -2f, 2f, -1f, 3f));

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

            SpriteFile rigFile =
                SpriteFile.forUri(
                    rigGlb.toUri(), "vikings/rig60", bounds, RenderConfig.NO_MIPMAP_CUTOFF, true, false, false);

            try (SpriteList rigList = new SpriteList(rigFile);
                InstancedSpriteRenderer renderer = new InstancedSpriteRenderer();
                FBO fbo = FBO.createSceneFBO(64, 64)) {
              assertEquals(60, rigList.getBoneCount());
              Sprite sprite = rigList.getSprite();
              assertEquals(2, sprite.getNumTextures());

              assertTrue(sprite.isCulled(0));
              assertEquals(0.0f, sprite.getAlphaTestValue(0), 1e-6f);
              assertEquals(1.0f, sprite.getEmissiveStrength(0), 1e-6f);

              assertFalse(sprite.isCulled(1));
              assertEquals(0.3f, sprite.getAlphaTestValue(1), 1e-6f);
              assertEquals(3.5f, sprite.getEmissiveStrength(1), 1e-6f);

              SpriteRenderer sr0 = new SpriteRenderer(rigList, 0, renderer);
              SpriteRenderer sr1 = new SpriteRenderer(rigList, 1, renderer);
              assertEquals(0, sr0.getTextureIndex());
              assertEquals(1, sr1.getTextureIndex());

              GlobalUniforms uniforms = new GlobalUniforms();
              CameraState camera = new CameraState();
              camera.setCamera(0f, -6f, 1f, 0f, 0f);
              camera.setView(new Matrix4f().identity(), 64, 64);

              fbo.bind();
              context.setViewport(0, 0, 64, 64);
              uniforms.update(context, camera, 0f, 0f, null, SceneLighting.CANONICAL);

              sr0.addOpaqueInstance(new Matrix4f(), Color.Linear.WHITE, Color.Linear.WHITE);
              sr1.addOpaqueInstance(new Matrix4f(), Color.Linear.WHITE, Color.Linear.WHITE);
              int offset = renderer.getOrEvaluateBoneOffset(rigList, 0, 0.5f);
              assertTrue(offset >= 0);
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

  @Test
  void spriteColorFormatIsPerVariantAndEmptyMaterialsRejected() {
    var opaque =
        new GltfMaterialSpec("a", null, null, null, null, GltfMaterialSpec.AlphaMode.OPAQUE, 0.5f, false, 1.0f);
    var mask = new GltfMaterialSpec("b", null, null, null, null, GltfMaterialSpec.AlphaMode.MASK, 0.5f, false, 1.0f);
    var blend = new GltfMaterialSpec("c", null, null, null, null, GltfMaterialSpec.AlphaMode.BLEND, 0.5f, false, 1.0f);

    assertEquals(TextureFile.Format.RGB, Sprite.colorFormatFor(opaque));
    assertEquals(TextureFile.Format.RGBA, Sprite.colorFormatFor(mask));
    assertEquals(TextureFile.Format.RGBA, Sprite.colorFormatFor(blend));

    assertThrows(
        IllegalArgumentException.class, () -> new Sprite(new GltfMaterialSpec[0], 3, 1, true, false, false, 0));
  }

  @Test
  void emissiveMapAddsHdrRadianceAndSuppressesOnRespond() {
    try (OffscreenGlContext gl = OffscreenGlContext.createIfSupported();
        GLRenderContext context = new GLRenderContext()) {
      Assumptions.assumeTrue(gl != null, "OpenGL 4.1 Core context unavailable in this environment");
      ScopedValue.where(RenderContext.CURRENT, context)
          .call(() -> {
            context.init();
            context.applyDefaults(false);
            OffscreenGlContext.clearGlErrors();

            // XY-plane quad viewed straight down -Z from (0, 0, 5).
            float[] verts = {-1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f};
            float[] norms = {0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f};
            float[] uvs = {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f};
            short[] indices = {0, 1, 2, 0, 2, 3};
            var bounds = new FixedBounds(-1f, 1f, -1f, 1f, -1f, 1f);

            try (var quad = SpriteList.createStaticMesh(verts, norms, uvs, indices, bounds, true, false);
                var blackAlbedo = Texture.createSolid1x1(0, 0, 0, 255);
                var greenEmissive = Texture.createSolid1x1(0, 255, 0, 255);
                var renderer = new InstancedSpriteRenderer();
                var fbo = FBO.createSceneFBO(16, 16)) {
              var uniforms = new GlobalUniforms();
              var camera = new CameraState();
              camera.setCamera(0f, 0f, 5f, -(float) Math.PI / 2f, 0f);
              camera.setView(new Matrix4f().ortho(-2f, 2f, -2f, 2f, -10f, 10f), 16, 16);
              var zeroLight = SceneLighting.create(45f, 0f, Color.Linear.BLACK, Color.Linear.BLACK);

              // Non-respond pass: black albedo + green emissive * 2.5 => linear HDR green > 2.0
              fbo.bind();
              context.setViewport(0, 0, 16, 16);
              context.clearColor(0f, 0f, 0f, 1f);
              context.clear(true, true);
              uniforms.update(context, camera, 0f, 0f, null, zeroLight);
              renderer.add(
                  quad,
                  0,
                  0f,
                  blackAlbedo,
                  null,
                  null,
                  greenEmissive,
                  2.5f,
                  false,
                  false,
                  true,
                  true,
                  new Matrix4f(),
                  Color.Linear.WHITE,
                  Color.Linear.WHITE);
              renderer.renderAll(context, camera);
              var pixel = BufferUtils.createFloatBuffer(4);
              GL30.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
              GL11.glReadPixels(8, 8, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
              fbo.unbind();
              assertTrue(pixel.get(1) > 2.0f, "Expected HDR green emissive > 2.0, got " + pixel.get(1));
              assertEquals(0.0f, pixel.get(0), 0.05f);

              // Respond pass (u_desaturate = 0.5): emissive must be suppressed (< 1.0)
              fbo.bind();
              context.setViewport(0, 0, 16, 16);
              context.clearColor(0f, 0f, 0f, 1f);
              context.clear(true, true);
              uniforms.update(context, camera, 0f, 0f, null, zeroLight);
              renderer.add(
                  quad,
                  0,
                  0f,
                  blackAlbedo,
                  null,
                  null,
                  greenEmissive,
                  2.5f,
                  true,
                  true,
                  false,
                  true,
                  new Matrix4f(),
                  Color.Linear.WHITE,
                  Color.Linear.WHITE);
              renderer.renderAll(context, camera);
              pixel.clear();
              GL30.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
              GL11.glReadPixels(8, 8, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
              fbo.unbind();
              assertTrue(pixel.get(1) < 1.0f, "Expected suppressed green emissive on respond, got " + pixel.get(1));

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
