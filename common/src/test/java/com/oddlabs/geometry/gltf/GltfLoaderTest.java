package com.oddlabs.geometry.gltf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link GltfLoader} and {@link GltfSceneGraph}, covering `+Z`-forward `(z, x, y)` basis permutation,
/// `.gltf` + `.bin` / self-contained `.glb` decoding, runtime `.glb` image-strip compaction, material specs, sparse TRS
/// evaluation, and malformed input rejection.
@NullMarked
final class GltfLoaderTest {

  static byte[] packGlb(String json, byte[] binData) {
    byte[] jsonRaw = json.getBytes(StandardCharsets.UTF_8);
    int jsonPad = (4 - (jsonRaw.length % 4)) % 4;
    int binPad = (4 - (binData.length % 4)) % 4;
    int jsonChunkLen = jsonRaw.length + jsonPad;
    int binChunkLen = binData.length + binPad;
    int totalLen = 12 + 8 + jsonChunkLen + (binData.length > 0 ? 8 + binChunkLen : 0);

    ByteBuffer buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
    buf.putInt(0x46546C67).putInt(2).putInt(totalLen);
    buf.putInt(jsonChunkLen).putInt(0x4E4F534A).put(jsonRaw);
    for (int i = 0; i < jsonPad; i++) {
      buf.put((byte) ' ');
    }
    if (binData.length > 0) {
      buf.putInt(binChunkLen).putInt(0x004E4942).put(binData);
      for (int i = 0; i < binPad; i++) {
        buf.put((byte) 0);
      }
    }
    return buf.array();
  }

  private static byte[] buildStaticTriangleBin(boolean includeEmbeddedPng) throws IOException {
    ByteArrayOutputStream binOut = new ByteArrayOutputStream();
    ByteBuffer idxBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
    idxBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    binOut.write(idxBuf.array());

    // glTF (+Z forward, +X left, +Y up) -> TT (+X forward, +Y left, +Z up) via (z_g, x_g, y_g):
    // TT (-3, 0, -0.5) <- glTF (0, -0.5, -3)
    // TT (1, 4, 2.5)   <- glTF (4, 2.5, 1)
    // TT (0, -1, 1)    <- glTF (-1, 1, 0)
    float[] posGltf = {
      0.0f, -0.5f, -3.0f,
      4.0f, 2.5f, 1.0f,
      -1.0f, 1.0f, 0.0f
    };
    // glTF +Y up (0, 1, 0) -> TT +Z up (0, 0, 1)
    float[] normGltf = {
      0.0f, 1.0f, 0.0f,
      0.0f, 1.0f, 0.0f,
      0.0f, 1.0f, 0.0f
    };
    float[] uvGltf = {
      0.0f, 1.0f,
      1.0f, 1.0f,
      0.0f, 0.25f
    };

    ByteBuffer attrBuf = ByteBuffer.allocate((9 + 9 + 6) * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    for (float v : posGltf) attrBuf.putFloat(v);
    for (float v : normGltf) attrBuf.putFloat(v);
    for (float v : uvGltf) attrBuf.putFloat(v);
    binOut.write(attrBuf.array());

    if (includeEmbeddedPng) {
      // Append 32 dummy PNG bytes at offset 104 to verify runtime compaction strips image-only bufferViews.
      byte[] fakePng = new byte[32];
      fakePng[0] = (byte) 0x89;
      fakePng[1] = 'P';
      fakePng[2] = 'N';
      fakePng[3] = 'G';
      binOut.write(fakePng);
    }
    return binOut.toByteArray();
  }

  private static String buildStaticTriangleJson(String bufferUriField, boolean embeddedImages, int binLength) {
    String imgBlock =
        embeddedImages
            ? """
            [
              {"name": "viking_warrior_rock", "bufferView": 4, "mimeType": "image/png"},
              {"name": "viking_warrior_rock_normal", "bufferView": 4, "mimeType": "image/png"},
              {"name": "viking_warrior_rock_orm", "bufferView": 4, "mimeType": "image/png"},
              {"name": "viking_warrior_rock_emissive", "bufferView": 4, "mimeType": "image/png"}
            ]
            """
            : """
            [
              {"uri": "textures/viking_warrior_rock.png"},
              {"uri": "textures/viking_warrior_rock_normal.png"},
              {"uri": "textures/viking_warrior_rock_orm.png"},
              {"uri": "textures/viking_warrior_rock_emissive.png"}
            ]
            """;
    String extraBv = embeddedImages ? ",{\"buffer\":0,\"byteOffset\":104,\"byteLength\":32}" : "";

    return """
    {
      "asset": {"version": "2.0"},
      "extensionsUsed": ["KHR_materials_variants", "KHR_materials_emissive_strength"],
      "extensions": {
        "KHR_materials_variants": {
          "variants": [{"name": "rock"}, {"name": "iron"}]
        }
      },
      "images": %s,
      "textures": [{"source": 0}, {"source": 1}, {"source": 2}, {"source": 3}],
      "materials": [
        {
          "name": "rock_mat",
          "alphaMode": "MASK",
          "alphaCutoff": 0.45,
          "doubleSided": true,
          "pbrMetallicRoughness": {
            "baseColorTexture": {"index": 0},
            "metallicRoughnessTexture": {"index": 2}
          },
          "normalTexture": {"index": 1},
          "occlusionTexture": {"index": 2},
          "emissiveTexture": {"index": 3},
          "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 2.0}},
          "extras": {"oddlabs": {"teamMask": "viking_warrior_rock_team"}}
        },
        {
          "name": "gen_iron",
          "extras": {"oddlabs": {"generator": "Iron"}}
        }
      ],
      "nodes": [
        {"name": "prop_mesh", "mesh": 0},
        {"name": "socket_chimney", "translation": [2.0, 3.0, 1.0]}
      ],
      "meshes": [
        {
          "name": "prop",
          "primitives": [
            {
              "attributes": {"POSITION": 1, "NORMAL": 2, "TEXCOORD_0": 3},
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
      "bufferViews": [
        {"buffer": 0, "byteOffset": 0, "byteLength": 6},
        {"buffer": 0, "byteOffset": 8, "byteLength": 36},
        {"buffer": 0, "byteOffset": 44, "byteLength": 36},
        {"buffer": 0, "byteOffset": 80, "byteLength": 24}%s
      ],
      "accessors": [
        {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
        {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
        {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC3"},
        {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC2"}
      ],
      "buffers": [{"byteLength": %d%s}]
    }
    """
        .formatted(imgBlock, extraBv, binLength, bufferUriField);
  }

  @Test
  void decodesSeparateGltfAndEmbeddedGlbAndCompactsRuntimeGlb(@TempDir Path tempDir) throws IOException {
    // 1. Standard multi-file .gltf + .bin
    byte[] rawBin = buildStaticTriangleBin(false);
    Path gltfPath = tempDir.resolve("prop.gltf");
    Files.write(tempDir.resolve("prop.bin"), rawBin);
    Files.writeString(gltfPath, buildStaticTriangleJson(",\"uri\":\"prop.bin\"", false, rawBin.length));

    GltfAsset fromGltf = GltfLoader.read(gltfPath);
    verifyStaticAsset(fromGltf);

    // 2. Self-contained .glb with embedded PNG bufferView -> compact to runtime .glb stripping PNG bytes
    byte[] embeddedBin = buildStaticTriangleBin(true);
    Path embeddedGlb = tempDir.resolve("embedded.glb");
    Files.write(embeddedGlb, packGlb(buildStaticTriangleJson("", true, embeddedBin.length), embeddedBin));

    byte[] runtimeBytes = GltfLoader.compileRuntime(GltfLoader.readSource(embeddedGlb)).runtimeGlbBytes();
    assertTrue(runtimeBytes.length < Files.size(embeddedGlb), "Expected embedded PNG slice to be stripped");
    GltfAsset fromRuntime = GltfLoader.read(runtimeBytes, "runtime.glb");
    verifyStaticAsset(fromRuntime);
  }

  private static void verifyStaticAsset(GltfAsset asset) {
    assertFalse(asset.isSkeletal());
    assertEquals(0, asset.sceneGraph().clipCount());
    assertEquals(3, asset.vertexCount());
    assertEquals(1, asset.triangleCount());

    assertArrayEquals(new float[] {-3.0f, 0.0f, -0.5f, 1.0f, 4.0f, 2.5f, 0.0f, -1.0f, 1.0f}, asset.vertices(), 1e-6f);
    assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f}, asset.normals(), 1e-6f);
    assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.75f}, asset.texCoords(), 1e-6f);

    // Material specs preserve explicit PBR slots, alphaMode, doubleSided, emissiveStrength, and oddlabs extras
    assertEquals(2, asset.materials().length);
    GltfMaterialSpec rock = asset.materials()[0];
    assertEquals("viking_warrior_rock", rock.albedoTexture());
    assertEquals("viking_warrior_rock_team", rock.teamTexture());
    assertEquals("viking_warrior_rock_normal", rock.normalTexture());
    assertEquals("viking_warrior_rock_orm", rock.ormTexture());
    assertEquals("viking_warrior_rock_emissive", rock.emissiveTexture());
    assertEquals(GltfMaterialSpec.AlphaMode.MASK, rock.alphaMode());
    assertEquals(0.45f, rock.alphaCutoff(), 1e-6f);
    assertTrue(rock.doubleSided());
    assertEquals(2.0f, rock.emissiveStrength(), 1e-6f);

    GltfMaterialSpec iron = asset.materials()[1];
    assertEquals("Generator:Iron", iron.albedoTexture());
    assertNull(iron.teamTexture());

    // Static socket_chimney glTF (2, 3, 1) -> TT (z_g, x_g, y_g) = (1, 2, 3)
    int sockIdx = asset.sceneGraph().findNodeIndex("socket_chimney");
    assertTrue(sockIdx >= 0);
    Matrix4f chimney = new Matrix4f();
    assertTrue(asset.sceneGraph().evaluateNodeWorld(sockIdx, 0, 0.0f, asset.sceneGraph().createScratch(), chimney));
    assertEquals(1.0f, chimney.m30(), 1e-6f);
    assertEquals(2.0f, chimney.m31(), 1e-6f);
    assertEquals(3.0f, chimney.m32(), 1e-6f);

    // Static model bounds emit NO synthetic "identity" animation!
    var boundsEntry = asset.computeModelBoundsEntry();
    assertTrue(boundsEntry.animations().isEmpty());
    assertEquals(List.of(-5.0f, -5.0f, -0.5f), boundsEntry.min());
    assertEquals(List.of(5.0f, 5.0f, 2.5f), boundsEntry.max());
  }

  @Test
  void evaluatesSkeletalSceneGraphSparseTrsAndChildSocketNode() throws IOException {
    // 1 triangle skinned to joint "root", with child "socket_weapon_hand" and TT translation (+5, 0, +1) -> glTF (0,
    // +1, +5)
    ByteBuffer binBuf = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    float[] posGltf = {0.0f, -0.5f, -3.0f, 4.0f, 2.5f, 1.0f, -1.0f, 1.0f, 0.0f};
    for (float v : posGltf) binBuf.putFloat(v);
    for (int i = 0; i < 3; i++) {
      binBuf.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0);
    }
    for (int i = 0; i < 3; i++) {
      binBuf.putFloat(1.0f).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    }
    float[] ibm = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    for (float v : ibm) binBuf.putFloat(v);
    // Keyframe times [0.0f, 0.5f]
    binBuf.putFloat(0.0f).putFloat(0.5f);
    // glTF translations: t=0 -> (0, 0, 0), t=0.5 -> (0, 1, 5) [TT (+5, 0, +1)]
    binBuf.putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    binBuf.putFloat(0.0f).putFloat(1.0f).putFloat(5.0f);
    byte[] bin = new byte[binBuf.position()];
    binBuf.flip();
    binBuf.get(bin);

    // Note: child node 1 ("socket_weapon_hand") is intentionally listed BEFORE parent node 2 ("root") to verify
    // topological sorting!
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [{"name": "tex"}],
          "nodes": [
            {"name": "skel_mesh", "mesh": 0, "skin": 0},
            {"name": "socket_weapon_hand", "translation": [0.25, 1.5, 0.5]},
            {"name": "warrior root", "children": [1]}
          ],
          "skins": [
            {"joints": [2], "inverseBindMatrices": 4}
          ],
          "meshes": [
            {
              "primitives": [
                {"attributes": {"POSITION": 1, "JOINTS_0": 2, "WEIGHTS_0": 3}, "indices": 0, "material": 0}
              ]
            }
          ],
          "animations": [
            {
              "name": "attack",
              "channels": [{"sampler": 0, "target": {"node": 2, "path": "translation"}}],
              "samplers": [{"input": 5, "output": 6, "interpolation": "LINEAR"}],
              "extras": {"oddlabs": {"loop": false, "worldUnitsPerCycle": 2.5}}
            }
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36},
            {"buffer": 0, "byteOffset": 44, "byteLength": 12},
            {"buffer": 0, "byteOffset": 56, "byteLength": 48},
            {"buffer": 0, "byteOffset": 104, "byteLength": 64},
            {"buffer": 0, "byteOffset": 168, "byteLength": 8},
            {"buffer": 0, "byteOffset": 176, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5121, "count": 3, "type": "VEC4"},
            {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 4, "componentType": 5126, "count": 1, "type": "MAT4"},
            {"bufferView": 5, "componentType": 5126, "count": 2, "type": "SCALAR"},
            {"bufferView": 6, "componentType": 5126, "count": 2, "type": "VEC3"}
          ],
          "buffers": [{"byteLength": %d}]
        }
        """
            .formatted(bin.length);

    GltfAsset asset = GltfLoader.read(packGlb(json, bin), "skel.glb");
    assertTrue(asset.isSkeletal());
    GltfSceneGraph graph = asset.sceneGraph();
    assertEquals(1, graph.jointCount());
    assertEquals(0, graph.findClipIndex("ATTACK"));
    // Exact node lookup only ("warrior root" resolves, retired legacy suffix "root" does not)
    assertEquals(2, graph.findNodeIndex("warrior root"));
    assertEquals(-1, graph.findNodeIndex("root"));
    int sockNode = graph.findNodeIndex("socket_weapon_hand");
    assertEquals(1, sockNode);

    // At halfway tick (1.25 out of wpc=2.5), root translates by (+2.5, 0, +0.5) and socket adds (+0.5, +0.25, +1.5) ->
    // (+3.0, +0.25, +2.0)
    GltfSceneGraph.Scratch scratch = graph.createScratch();
    Matrix4f sockMat = new Matrix4f();
    assertTrue(graph.evaluateNodeWorld(sockNode, 0, 1.25f, scratch, sockMat));
    assertEquals(3.0f, sockMat.m30(), 1e-5f);
    assertEquals(0.25f, sockMat.m31(), 1e-5f);
    assertEquals(2.0f, sockMat.m32(), 1e-5f);

    var boundsEntry = asset.computeModelBoundsEntry();
    float expectedRadius = (float) Math.sqrt(6.0f * 6.0f + 4.0f * 4.0f);
    assertEquals(expectedRadius, boundsEntry.max().get(0), 1e-5f);
    assertEquals(-0.5f, boundsEntry.min().get(2), 1e-5f);
    assertEquals(3.5f, boundsEntry.max().get(2), 1e-5f);
    assertEquals(GeometryBoundsManifest.PlaybackType.PLAIN, boundsEntry.animations().get("attack").type());
    assertEquals(2.5f, boundsEntry.animations().get("attack").wpc(), 1e-6f);
  }

  @Test
  void sharedInputAccessorDeduplicatesChannelTimestampsAndSegmentCacheMatchesFreshScratch() throws IOException {
    ByteBuffer binBuf = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
    // 0: indices (6 bytes + 2 pad = 8)
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    int posOffset = binBuf.position();
    // 1: positions (36 bytes)
    float[] posGltf = {0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f};
    for (float v : posGltf) binBuf.putFloat(v);
    int jointsOffset = binBuf.position();
    // 2: joints (12 bytes)
    for (int i = 0; i < 3; i++) {
      binBuf.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0);
    }
    int weightsOffset = binBuf.position();
    // 3: weights (48 bytes)
    for (int i = 0; i < 3; i++) {
      binBuf.putFloat(1.0f).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
    }
    int ibmOffset = binBuf.position();
    // 4: IBM (64 bytes)
    float[] ibm = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    for (float v : ibm) binBuf.putFloat(v);
    int timesAOffset = binBuf.position();
    // 5: shared timestamps A [0.0, 0.25, 0.5, 1.0] (16 bytes)
    float[] timesA = {0.0f, 0.25f, 0.5f, 1.0f};
    for (float t : timesA) binBuf.putFloat(t);
    int timesBOffset = binBuf.position();
    // 6: distinct timestamps B [0.0, 0.5, 1.0] (12 bytes)
    float[] timesB = {0.0f, 0.5f, 1.0f};
    for (float t : timesB) binBuf.putFloat(t);
    int transAOffset = binBuf.position();
    // 7: translation values for timesA (4 * 3 * 4 = 48 bytes)
    float[] transA = {
      0.0f, 0.0f, 0.0f,
      1.0f, 2.0f, 0.0f,
      2.0f, 0.0f, 3.0f,
      0.0f, 0.0f, 0.0f
    };
    for (float v : transA) binBuf.putFloat(v);
    int rotAOffset = binBuf.position();
    // 8: rotation values (STEP) for timesA (4 * 4 * 4 = 64 bytes)
    float s = (float) Math.sin(Math.PI / 4.0);
    float c = (float) Math.cos(Math.PI / 4.0);
    float[] rotA = {0.0f, 0.0f, 0.0f, 1.0f, 0.0f, s, 0.0f, c, s, 0.0f, 0.0f, c, 0.0f, 0.0f, 0.0f, 1.0f};
    for (float v : rotA) binBuf.putFloat(v);
    int scaleBOffset = binBuf.position();
    // 9: scale values for timesB (3 * 3 * 4 = 36 bytes)
    float[] scaleB = {
      1.0f, 1.0f, 1.0f,
      2.0f, 1.5f, 0.5f,
      1.0f, 1.0f, 1.0f
    };
    for (float v : scaleB) binBuf.putFloat(v);

    byte[] bin = new byte[binBuf.position()];
    binBuf.flip();
    binBuf.get(bin);

    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [{"name": "tex"}],
          "nodes": [
            {"name": "skel_mesh", "mesh": 0, "skin": 0},
            {"name": "socket_tip", "translation": [0.5, 0.0, 0.0]},
            {"name": "root", "children": [1]}
          ],
          "skins": [{"joints": [2], "inverseBindMatrices": 4}],
          "meshes": [
            {
              "primitives": [
                {"attributes": {"POSITION": 1, "JOINTS_0": 2, "WEIGHTS_0": 3}, "indices": 0, "material": 0}
              ]
            }
          ],
          "animations": [
            {
              "name": "mixed",
              "channels": [
                {"sampler": 0, "target": {"node": 2, "path": "translation"}},
                {"sampler": 1, "target": {"node": 2, "path": "rotation"}},
                {"sampler": 2, "target": {"node": 2, "path": "scale"}}
              ],
              "samplers": [
                {"input": 5, "output": 7, "interpolation": "LINEAR"},
                {"input": 5, "output": 8, "interpolation": "STEP"},
                {"input": 6, "output": 9, "interpolation": "LINEAR"}
              ],
              "extras": {"oddlabs": {"loop": true, "worldUnitsPerCycle": 1.0}}
            }
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": %d, "byteLength": 36},
            {"buffer": 0, "byteOffset": %d, "byteLength": 12},
            {"buffer": 0, "byteOffset": %d, "byteLength": 48},
            {"buffer": 0, "byteOffset": %d, "byteLength": 64},
            {"buffer": 0, "byteOffset": %d, "byteLength": 16},
            {"buffer": 0, "byteOffset": %d, "byteLength": 12},
            {"buffer": 0, "byteOffset": %d, "byteLength": 48},
            {"buffer": 0, "byteOffset": %d, "byteLength": 64},
            {"buffer": 0, "byteOffset": %d, "byteLength": 36}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5121, "count": 3, "type": "VEC4"},
            {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 4, "componentType": 5126, "count": 1, "type": "MAT4"},
            {"bufferView": 5, "componentType": 5126, "count": 4, "type": "SCALAR"},
            {"bufferView": 6, "componentType": 5126, "count": 3, "type": "SCALAR"},
            {"bufferView": 7, "componentType": 5126, "count": 4, "type": "VEC3"},
            {"bufferView": 8, "componentType": 5126, "count": 4, "type": "VEC4"},
            {"bufferView": 9, "componentType": 5126, "count": 3, "type": "VEC3"}
          ],
          "buffers": [{"byteLength": %d}]
        }
        """
            .formatted(
                posOffset,
                jointsOffset,
                weightsOffset,
                ibmOffset,
                timesAOffset,
                timesBOffset,
                transAOffset,
                rotAOffset,
                scaleBOffset,
                bin.length);

    GltfAsset asset = GltfLoader.read(packGlb(json, bin), "shared_times.glb");
    GltfSceneGraph graph = asset.sceneGraph();
    GltfSceneGraph.AnimationClip clip = graph.clip(0);
    assertSame(clip.channels()[0].times(), clip.channels()[1].times());
    assertNotSame(clip.channels()[0].times(), clip.channels()[2].times());
    assertArrayEquals(new float[] {0.0f, 0.25f, 0.5f, 1.0f}, clip.distinctKeyframeTimes(), 1e-6f);

    GltfSceneGraph.Scratch reusedScratch = graph.createScratch();
    Matrix4f[] cachedJoints = new Matrix4f[] {new Matrix4f()};
    Matrix4f[] freshJoints = new Matrix4f[] {new Matrix4f()};
    Matrix4f cachedSocket = new Matrix4f();
    Matrix4f freshSocket = new Matrix4f();
    int socketIdx = graph.findNodeIndex("socket_tip");

    float[] probeTimes = {0.0f, 0.1f, 0.25f, 0.3f, 0.5f, 0.75f, 1.0f, 0.05f, 0.8f, 0.15f, 0.25f, 0.5f};
    for (float t : probeTimes) {
      assertTrue(graph.evaluateJointsAtTime(0, t, reusedScratch, cachedJoints));
      assertTrue(graph.evaluateJointsAtTime(0, t, graph.createScratch(), freshJoints));
      assertEquals(freshJoints[0], cachedJoints[0]);

      assertTrue(graph.evaluateNodeWorld(socketIdx, 0, t, reusedScratch, cachedSocket));
      assertTrue(graph.evaluateNodeWorld(socketIdx, 0, t, graph.createScratch(), freshSocket));
      assertEquals(freshSocket, cachedSocket);
    }
  }

  @Test
  void rejectsMalformedHeadersChunksCyclesAndOutOfBoundsAccessors() {
    assertThrows(IOException.class, () -> GltfLoader.read(new byte[] {1, 2, 3}, "short.glb"));

    ByteBuffer badMagic = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
    badMagic.putInt(0x12345678).putInt(2).putInt(20).putInt(0).putInt(0x4E4F534A);
    assertThrows(IOException.class, () -> GltfLoader.read(badMagic.array(), "bad_magic.glb"));

    ByteBuffer badVer = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
    badVer.putInt(0x46546C67).putInt(1).putInt(20).putInt(0).putInt(0x4E4F534A);
    assertThrows(IOException.class, () -> GltfLoader.read(badVer.array(), "bad_ver.glb"));

    assertThrows(IOException.class, () -> GltfLoader.read(packGlb("{bad json", new byte[0]), "bad_json.glb"));

    // Cycle in scene nodes (0 -> 1 -> 0) must be rejected
    String cycleJson =
        """
        {
          "asset": {"version": "2.0"},
          "nodes": [{"children": [1]}, {"children": [0]}],
          "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}],
          "bufferViews": [{"buffer": 0, "byteOffset": 0, "byteLength": 36}],
          "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"}],
          "buffers": [{"byteLength": 36}]
        }
        """;
    assertThrows(IOException.class, () -> GltfLoader.read(packGlb(cycleJson, new byte[36]), "cycle.glb"));

    // Out-of-bounds bufferView length
    String oobJson =
        """
        {
          "asset": {"version": "2.0"},
          "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}],
          "bufferViews": [{"buffer": 0, "byteOffset": 0, "byteLength": 999}],
          "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"}],
          "buffers": [{"byteLength": 12}]
        }
        """;
    assertThrows(IOException.class, () -> GltfLoader.read(packGlb(oobJson, new byte[12]), "oob.glb"));
  }

  @Test
  void evaluatesCubicSplineTranslationAndRotationAndRejectsMismatchedSamplerCounts() throws IOException {
    ByteBuffer binBuf = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
    // 0: indices (6 + 2 pad)
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    int posOff = binBuf.position();
    // 1: positions (36)
    float[] pos = {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f};
    for (float v : pos) binBuf.putFloat(v);
    int jointsOff = binBuf.position();
    // 2: joints (12)
    for (int i = 0; i < 3; i++) {
      binBuf.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0);
    }
    int weightsOff = binBuf.position();
    // 3: weights (48)
    for (int i = 0; i < 3; i++) {
      binBuf.putFloat(1f).putFloat(0f).putFloat(0f).putFloat(0f);
    }
    int ibmOff = binBuf.position();
    // 4: IBM (64)
    float[] ibm = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    for (float v : ibm) binBuf.putFloat(v);
    int timesOff = binBuf.position();
    // 5: times [0.0f, 2.0f] (8)
    binBuf.putFloat(0.0f).putFloat(2.0f);
    int transCubicOff = binBuf.position();
    // 6: CUBICSPLINE translation (in0, v0, out0, in1, v1, out1) along glTF +Z (TT +X):
    // v0 = 0, out0 = 4, in1 = 0, v1 = 2 -> at t = 1.0 (s = 0.5, dt = 2.0):
    // h00*0 + h10*4 + h01*2 + h11*0 = 0.5*2 + 0.25*4 = 2.0f
    float[] transCubic = {
      0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 4f,
      0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f
    };
    for (float v : transCubic) binBuf.putFloat(v);
    int rotCubicOff = binBuf.position();
    // 7: CUBICSPLINE rotation (identity -> 90deg around glTF +Y / TT +Z)
    float s = (float) Math.sin(Math.PI / 4.0);
    float c = (float) Math.cos(Math.PI / 4.0);
    float[] rotCubic = {0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, s, 0f, c, 0f, 0f, 0f, 0f};
    for (float v : rotCubic) binBuf.putFloat(v);

    byte[] bin = new byte[binBuf.position()];
    binBuf.flip();
    binBuf.get(bin);

    // Node 1 (root, animated) -> Node 2 (explicit matrix, static) -> Node 3 (animated child) -> Node 4 (socket)
    // Sibling node 5 is also animated to ensure ancestor-only evaluation ignores unrelated branches.
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [{"name": "tex"}],
          "nodes": [
            {"name": "mesh_node", "mesh": 0, "skin": 0},
            {"name": "root", "children": [2, 5]},
            {"name": "mid_mat", "matrix": [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,1,0,1], "children": [3]},
            {"name": "child_rot", "children": [4]},
            {"name": "socket_leaf", "translation": [0.0, 0.0, 1.0]},
            {"name": "sibling_ignored"}
          ],
          "skins": [{"joints": [1], "inverseBindMatrices": 4}],
          "meshes": [
            {
              "primitives": [
                {"attributes": {"POSITION": 1, "JOINTS_0": 2, "WEIGHTS_0": 3}, "indices": 0, "material": 0}
              ]
            }
          ],
          "animations": [
            {
              "name": "cubic",
              "channels": [
                {"sampler": 0, "target": {"node": 1, "path": "translation"}},
                {"sampler": 1, "target": {"node": 3, "path": "rotation"}},
                {"sampler": 0, "target": {"node": 5, "path": "translation"}}
              ],
              "samplers": [
                {"input": 5, "output": 6, "interpolation": "CUBICSPLINE"},
                {"input": 5, "output": 7, "interpolation": "CUBICSPLINE"}
              ],
              "extras": {"oddlabs": {"loop": false, "worldUnitsPerCycle": 2.0}}
            }
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": %d, "byteLength": 36},
            {"buffer": 0, "byteOffset": %d, "byteLength": 12},
            {"buffer": 0, "byteOffset": %d, "byteLength": 48},
            {"buffer": 0, "byteOffset": %d, "byteLength": 64},
            {"buffer": 0, "byteOffset": %d, "byteLength": 8},
            {"buffer": 0, "byteOffset": %d, "byteLength": 72},
            {"buffer": 0, "byteOffset": %d, "byteLength": 96}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5121, "count": 3, "type": "VEC4"},
            {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 4, "componentType": 5126, "count": 1, "type": "MAT4"},
            {"bufferView": 5, "componentType": 5126, "count": 2, "type": "SCALAR"},
            {"bufferView": 6, "componentType": 5126, "count": 6, "type": "VEC3"},
            {"bufferView": 7, "componentType": 5126, "count": 6, "type": "VEC4"}
          ],
          "buffers": [{"byteLength": %d}]
        }
        """
            .formatted(posOff, jointsOff, weightsOff, ibmOff, timesOff, transCubicOff, rotCubicOff, bin.length);

    GltfAsset asset = GltfLoader.read(packGlb(json, bin), "cubic.glb");
    GltfSceneGraph graph = asset.sceneGraph();
    GltfSceneGraph.Scratch scratch = graph.createScratch();

    // At t = 1.0 (animTicks = 1.0 with wpc = 2.0):
    // root translated TT (+2, 0, 0) via CUBICSPLINE Hermite curve
    // mid_mat explicit matrix adds glTF (0, 1, 0) -> TT (0, 0, +1)
    // child_rot rotated +45deg around glTF +Y (TT +Z)
    // socket_leaf local glTF (0, 0, 1) -> TT (1, 0, 0) rotated +45deg around Z -> (sqrt(0.5), sqrt(0.5), 0)
    Matrix4f leaf = new Matrix4f();
    int leafIdx = graph.findNodeIndex("socket_leaf");
    assertTrue(graph.evaluateNodeWorld(leafIdx, 0, 1.0f, scratch, leaf));
    assertEquals(2.0f + (float) Math.sqrt(0.5), leaf.m30(), 1e-4f);
    assertEquals((float) Math.sqrt(0.5), leaf.m31(), 1e-4f);
    assertEquals(1.0f, leaf.m32(), 1e-4f);

    // Mismatched CUBICSPLINE sampler output count (2 instead of 3 * 2 = 6) must be rejected.
    String badCountJson = json.replace("\"count\": 6, \"type\": \"VEC3\"", "\"count\": 2, \"type\": \"VEC3\"");
    assertThrows(IOException.class, () -> GltfLoader.read(packGlb(badCountJson, bin), "bad_cubic_count.glb"));
  }

  @Test
  void decodesAndCompactsMultiBufferGltfAndRejectsOutOfRangeBufferIndex(@TempDir Path tempDir) throws IOException {
    ByteBuffer geomBuf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    geomBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    // glTF (0, 0, 0), (1, 0, 0), (0, 1, 0) -> TT (0, 0, 0), (0, 1, 0), (0, 0, 1)
    float[] pos = {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f};
    for (float v : pos) geomBuf.putFloat(v);

    ByteBuffer uvBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
    float[] uvs = {0f, 1f, 1f, 1f, 0f, 0f};
    for (float v : uvs) uvBuf.putFloat(v);

    Path gltfPath = tempDir.resolve("multi.gltf");
    Files.write(tempDir.resolve("geom.bin"), geomBuf.array());
    Files.write(tempDir.resolve("uv.bin"), uvBuf.array());
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [{"name": "tex"}],
          "nodes": [{"name": "multi", "mesh": 0}],
          "meshes": [
            {"primitives": [{"attributes": {"POSITION": 1, "TEXCOORD_0": 2}, "indices": 0, "material": 0}]}
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36},
            {"buffer": 1, "byteOffset": 0, "byteLength": 24}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC2"}
          ],
          "buffers": [
            {"uri": "geom.bin", "byteLength": 44},
            {"uri": "uv.bin", "byteLength": 24}
          ]
        }
        """;
    Files.writeString(gltfPath, json);

    GltfLoader.GltfSource source = GltfLoader.readSource(gltfPath);
    assertEquals(2, source.externalBuffers().size());
    GltfLoader.CompiledGltf compiled = GltfLoader.compileRuntime(source);
    assertArrayEquals(new float[] {0f, 0f, 1f, 0f, 0f, 1f}, compiled.asset().texCoords(), 1e-6f);

    // Consolidated runtime .glb must load cleanly as a single self-contained buffer: 0 container.
    GltfAsset reparsed = GltfLoader.read(compiled.runtimeGlbBytes(), "multi_runtime.glb");
    assertEquals(3, reparsed.vertexCount());
    assertArrayEquals(new float[] {0f, 0f, 1f, 0f, 0f, 1f}, reparsed.texCoords(), 1e-6f);

    // Out-of-range bufferView.buffer index (2 when only 2 buffers exist) must be rejected.
    Path badBufGltf = tempDir.resolve("bad_buf.gltf");
    Files.writeString(badBufGltf, json.replace("\"buffer\": 1", "\"buffer\": 2"));
    assertThrows(IOException.class, () -> GltfLoader.read(badBufGltf));
  }

  @Test
  void rejectsMissingOrTruncatedExternalBinBuffer(@TempDir Path tempDir) throws Exception {
    var missingGltf = tempDir.resolve("missing.gltf");
    var json =
        """
        {
          "asset": {"version": "2.0"},
          "meshes": [{"primitives": [{"attributes": {"POSITION": 1}, "indices": 0}]}],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"}
          ],
          "buffers": [{"uri": "external.bin", "byteLength": 44}]
        }
        """;
    Files.writeString(missingGltf, json);

    assertThrows(IOException.class, () -> GltfLoader.readSource(missingGltf));

    Files.write(tempDir.resolve("external.bin"), new byte[12]);
    var truncatedSource = GltfLoader.readSource(missingGltf);
    assertThrows(IOException.class, () -> GltfLoader.compileRuntime(truncatedSource));
  }

  @Test
  void rejectsGltfWithNoResolvableMaterials() throws IOException {
    var bin = buildStaticTriangleBin(false);
    var noMaterialsJson =
        """
        {
          "asset": {"version": "2.0"},
          "meshes": [{"primitives": [{"attributes": {"POSITION": 1}, "indices": 0}]}],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 6},
            {"buffer": 0, "byteOffset": 8, "byteLength": 36}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"}
          ],
          "buffers": [{"byteLength": %d}]
        }
        """
            .formatted(bin.length);
    assertThrows(IOException.class, () -> GltfLoader.read(packGlb(noMaterialsJson, bin), "no_materials.glb"));

    var emptyMaterialJson = noMaterialsJson.replace("\"meshes\":", "\"materials\": [{}],\n  \"meshes\":");
    assertThrows(IOException.class, () -> GltfLoader.read(packGlb(emptyMaterialJson, bin), "empty_material.glb"));
  }
}
