package com.oddlabs.tt.engine.resource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link SpriteFile} equality semantics, glTF `.glb` loading, and {@link SpriteFileFactory}.
@NullMarked
final class SpriteFileTest {

  private static GeometryBounds.ModelBounds modelBoundsWithMaxX(float maxX) {
    return new GeometryBounds.ModelBounds(new FixedBounds(-maxX, maxX, -maxX, maxX, 0f, 1f));
  }

  @Test
  void equalsDistinguishesModelBoundsForSameLogicalId() {
    GeometryBounds.ModelBounds boundsA1 = modelBoundsWithMaxX(1.0f);
    GeometryBounds.ModelBounds boundsA2 = modelBoundsWithMaxX(1.0f);
    GeometryBounds.ModelBounds boundsB = modelBoundsWithMaxX(2.0f);

    SpriteFile fileA1 = new SpriteFile("test/sprite", boundsA1, 0, true, false);
    SpriteFile fileA2 = new SpriteFile("test/sprite", boundsA2, 0, true, false);
    SpriteFile fileB = new SpriteFile("test/sprite", boundsB, 0, true, false);

    assertEquals(fileA1, fileA2);
    assertNotEquals(fileA1, fileB);
  }

  @Test
  void factoryResolvesBoundsFromRegistry() throws IOException {
    String json =
        """
        {
          "version": 2,
          "models": {
            "test/sprite": {
              "min": [-1.5, -1.5, 0.0],
              "max": [1.5, 1.5, 1.0],
              "animations": {}
            }
          }
        }
        """;
    GeometryBounds registry =
        GeometryBounds.load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "test.json");
    SpriteFileFactory factory = new SpriteFileFactory(registry);
    SpriteFile file = factory.standard("test/sprite");

    assertEquals(modelBoundsWithMaxX(1.5f), file.getModelBounds());
    assertEquals("test/sprite", file.getLogicalId());
  }

  @Test
  void rejectsInvalidLogicalIdsAndMissingResources() {
    GeometryBounds.ModelBounds bounds = modelBoundsWithMaxX(1.0f);
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("", bounds, 0, true, false));
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("/test/sprite", bounds, 0, true, false));
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("test/sprite.binsprite", bounds, 0, true, false));
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("test/sprite.glb", bounds, 0, true, false));
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("test/sprite.gltf", bounds, 0, true, false));
    assertThrows(IllegalArgumentException.class, () -> new SpriteFile("../escape", bounds, 0, true, false));
    assertThrows(UncheckedIOException.class, () -> new SpriteFile("test/does_not_exist", bounds, 0, true, false));
  }

  @Test
  void forUriLoadsGlbCpuMeshAndDistinguishesFlagsInEquals(@TempDir Path tempDir) throws IOException {
    ByteBuffer binBuf = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN);
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    // glTF +Z-forward (3, 2, 1), (6, 5, 4), (0, 0, 0) -> TT Z-up (z_g, x_g, y_g) = (1, 3, 2), (4, 6, 5), (0, 0, 0)
    float[] posAndUv = {3.0f, 2.0f, 1.0f, 6.0f, 5.0f, 4.0f, 0.0f, 0.0f, 0.0f, 0.25f, 0.75f, 0.5f, 0.5f, 1.0f, 0.0f};
    for (float v : posAndUv) {
      binBuf.putFloat(v);
    }
    byte[] bin = binBuf.array();
    String json =
        """
        {
          "asset": {"version": "2.0"},
          "materials": [{"extras": {"oddlabs": {"generator": "Rock"}}}],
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
    byte[] jsonRaw = json.getBytes(StandardCharsets.UTF_8);
    int pad = (4 - (jsonRaw.length % 4)) % 4;
    int jsonLen = jsonRaw.length + pad;
    ByteBuffer glb = ByteBuffer.allocate(12 + 8 + jsonLen + 8 + bin.length).order(ByteOrder.LITTLE_ENDIAN);
    glb.putInt(0x46546C67).putInt(2).putInt(glb.capacity());
    glb.putInt(jsonLen).putInt(0x4E4F534A).put(jsonRaw);
    for (int i = 0; i < pad; i++) {
      glb.put((byte) ' ');
    }
    glb.putInt(bin.length).putInt(0x004E4942).put(bin);

    Path glbPath = tempDir.resolve("rock.glb");
    Files.write(glbPath, glb.array());

    var bounds = modelBoundsWithMaxX(5.0f);
    var litFile = SpriteFile.forUri(glbPath.toUri(), "misc/rock_1", bounds, 0, true, false, false);
    var unlitFile = SpriteFile.forUri(glbPath.toUri(), "misc/rock_1", bounds, 0, false, false, false);

    assertNotEquals(litFile, unlitFile);

    var cpuMesh = litFile.loadCpuMesh();
    assertArrayEquals(new short[] {0, 1, 2}, cpuMesh.indices());
    assertArrayEquals(new float[] {1.0f, 3.0f, 2.0f, 4.0f, 6.0f, 5.0f, 0.0f, 0.0f, 0.0f}, cpuMesh.vertices(), 1e-6f);
    assertArrayEquals(new float[] {0.25f, 0.25f, 0.5f, 0.5f, 1.0f, 1.0f}, cpuMesh.texcoords(), 1e-6f);
    assertNull(cpuMesh.boneIndices());
    assertNull(cpuMesh.boneWeights());
  }
}
