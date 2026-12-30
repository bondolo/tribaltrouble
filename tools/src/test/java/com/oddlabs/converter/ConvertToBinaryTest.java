package com.oddlabs.converter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link ConvertToBinary} glTF 2.0 compilation and `geometry-bounds.json` v2 generation.
@NullMarked
final class ConvertToBinaryTest {

  private static byte[] buildStaticBin(float minZ, float maxZ, float xOffset) {
    ByteBuffer binBuf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    binBuf.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
    // glTF +Z-forward (y_tt, z_tt, x_tt) matching TT Z-up (-3 + xOffset, 0, minZ), (1 + xOffset, 4, maxZ), (xOffset,
    // -1, 1)
    float[] posGltf = {0.0f, minZ, -3.0f + xOffset, 4.0f, maxZ, 1.0f + xOffset, -1.0f, 1.0f, xOffset};
    for (float v : posGltf) {
      binBuf.putFloat(v);
    }
    return binBuf.array();
  }

  private static String staticGltfJson(String bufferUriClause) {
    return """
    {
      "asset": {"version": "2.0"},
      "materials": [{"name": "viking_buildings_hi"}],
      "nodes": [{"name": "quarters_built", "mesh": 0}],
      "meshes": [
        {"primitives": [{"attributes": {"POSITION": 1}, "indices": 0, "material": 0}]}
      ],
      "bufferViews": [
        {"buffer": 0, "byteOffset": 0, "byteLength": 6},
        {"buffer": 0, "byteOffset": 8, "byteLength": 36}
      ],
      "accessors": [
        {"bufferView": 0, "componentType": 5123, "count": 3, "type": "SCALAR"},
        {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"}
      ],
      "buffers": [{%s"byteLength": 44}]
    }
    """
        .formatted(bufferUriClause);
  }

  private static byte[] buildStaticGlb(float minZ, float maxZ, float xOffset) {
    byte[] bin = buildStaticBin(minZ, maxZ, xOffset);
    byte[] jsonRaw = staticGltfJson("").getBytes(StandardCharsets.UTF_8);
    int jsonPad = (4 - (jsonRaw.length % 4)) % 4;
    int jsonChunkLen = jsonRaw.length + jsonPad;
    int totalLen = 12 + 8 + jsonChunkLen + 8 + bin.length;
    ByteBuffer glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
    glb.putInt(0x46546C67).putInt(2).putInt(totalLen);
    glb.putInt(jsonChunkLen).putInt(0x4E4F534A).put(jsonRaw);
    for (int i = 0; i < jsonPad; i++) {
      glb.put((byte) ' ');
    }
    glb.putInt(bin.length).putInt(0x004E4942).put(bin);
    return glb.array();
  }

  @Test
  void compilesSeparateGltfAndGlbAndEmitsBoundsManifest(@TempDir Path tempDir) throws Exception {
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");

    Path quartersDir = modelsDir.resolve("vikings/quarters");
    Files.createDirectories(quartersDir);
    Files.write(quartersDir.resolve("built.bin"), buildStaticBin(-0.5005f, 2.5005f, 0.0f));
    Files.writeString(quartersDir.resolve("built.gltf"), staticGltfJson("\"uri\": \"built.bin\", "));

    Path glbOnly = modelsDir.resolve("natives/totem_new.glb");
    Files.createDirectories(glbOnly.getParent());
    Files.write(glbOnly, buildStaticGlb(0.0f, 3.0f, 0.0f));

    ConvertToBinary.convert(modelsDir, buildDir, boundsFile);

    Path runtimeGltf = buildDir.resolve("vikings/quarters/built.glb");
    assertTrue(Files.exists(runtimeGltf), "Multi-file .gltf + .bin must compile to a runtime .glb");
    assertEquals(3, GltfLoader.read(runtimeGltf).vertexCount());
    assertTrue(Files.exists(buildDir.resolve("natives/totem_new.glb")));

    GeometryBoundsManifest manifest;
    try (var in = Files.newInputStream(boundsFile)) {
      manifest = GeometryBoundsCodec.read(in, boundsFile.toString());
    }
    assertEquals(GeometryBoundsManifest.FORMAT_VERSION, manifest.version());
    assertEquals(List.of("natives/totem_new", "vikings/quarters/built"), List.copyOf(manifest.models().keySet()));

    var quartersModel = manifest.models().get("vikings/quarters/built");
    assertEquals(-0.5005f, quartersModel.min().get(2));
    assertEquals(2.5005f, quartersModel.max().get(2));
    assertTrue(quartersModel.animations().isEmpty());

    var totemModel = manifest.models().get("natives/totem_new");
    assertEquals(0.0f, totemModel.min().get(2));
    assertEquals(3.0f, totemModel.max().get(2));
    assertTrue(totemModel.animations().isEmpty());
  }

  @Test
  void rejectsDuplicateFormatsInvalidLogicalIdsAndMissingOrEmptyModelsDir(@TempDir Path tempDir) throws Exception {
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");

    // 1. Missing directory
    assertThrows(IOException.class, () -> ConvertToBinary.convert(modelsDir, buildDir, boundsFile));

    // 2. Empty directory
    Files.createDirectories(modelsDir);
    assertThrows(IOException.class, () -> ConvertToBinary.convert(modelsDir, buildDir, boundsFile));

    // 3. Duplicate .gltf and .glb for the same logical ID
    Path dupDir = modelsDir.resolve("vikings");
    Files.createDirectories(dupDir);
    Files.write(dupDir.resolve("dup.glb"), buildStaticGlb(0.0f, 1.0f, 0.0f));
    Files.write(dupDir.resolve("dup.bin"), buildStaticBin(0.0f, 1.0f, 0.0f));
    Files.writeString(dupDir.resolve("dup.gltf"), staticGltfJson("\"uri\": \"dup.bin\", "));
    assertThrows(IllegalArgumentException.class, () -> ConvertToBinary.convert(modelsDir, buildDir, boundsFile));
    Files.delete(dupDir.resolve("dup.gltf"));
    Files.delete(dupDir.resolve("dup.bin"));
    Files.delete(dupDir.resolve("dup.glb"));

    // 4. Invalid logical ID (no group prefix)
    Files.write(modelsDir.resolve("orphan.glb"), buildStaticGlb(0.0f, 1.0f, 0.0f));
    assertThrows(IllegalArgumentException.class, () -> ConvertToBinary.convert(modelsDir, buildDir, boundsFile));
  }

  @Test
  void incrementalStampCachesUnchangedOutputsAndPrunesStaleFiles(@TempDir Path tempDir) throws Exception {
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Path stampFile = tempDir.resolve("stamps/geometry.sha256");

    Path quartersDir = modelsDir.resolve("vikings/quarters");
    Files.createDirectories(quartersDir);
    Files.write(quartersDir.resolve("built.bin"), buildStaticBin(0.0f, 2.0f, 0.0f));
    Files.writeString(quartersDir.resolve("built.gltf"), staticGltfJson("\"uri\": \"built.bin\", "));

    Path totem = modelsDir.resolve("natives/totem.glb");
    Files.createDirectories(totem.getParent());
    Files.write(totem, buildStaticGlb(0.0f, 3.0f, 0.0f));

    // Seed a stale legacy file to verify pruning
    Path staleBin = buildDir.resolve("vikings/legacy.binsprite");
    Files.createDirectories(staleBin.getParent());
    Files.writeString(staleBin, "stale");

    // 1. Cold build compiles both and prunes stale file
    var s1 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(2, 0, 1), s1);
    assertFalse(Files.exists(staleBin));

    // 2. Warm rebuild with no changes hits cache for both
    var s2 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(0, 2, 0), s2);

    // 3. Updating one .bin recompiles only that sprite
    Files.write(quartersDir.resolve("built.bin"), buildStaticBin(0.0f, 2.25f, 0.0f));
    var s3 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(1, 1, 0), s3);

    // 4. Deleting one output .glb recompiles only the missing .glb
    Files.delete(buildDir.resolve("natives/totem.glb"));
    var s4 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(1, 1, 0), s4);
    assertTrue(Files.isRegularFile(buildDir.resolve("natives/totem.glb")));

    // 5. Removing a source model prunes its orphaned output .glb
    Files.delete(totem);
    var s5 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(0, 1, 1), s5);
    assertFalse(Files.exists(buildDir.resolve("natives/totem.glb")));

    // 6. Changing toolFingerprint invalidates cached entries and forces recompile
    var s6 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v2");
    assertEquals(new ConvertToBinary.Stats(1, 0, 0), s6);

    // 7. Corrupt or legacy-kind stamp file gracefully falls back to a full rebuild
    Files.writeString(stampFile, "tool=tool-v2\nxml\tvikings/quarters/built\tabc\t{}\n", StandardCharsets.UTF_8);
    var s7 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v2");
    assertEquals(new ConvertToBinary.Stats(1, 0, 0), s7);

    Files.writeString(stampFile, "corrupt-header", StandardCharsets.UTF_8);
    var s8 = ConvertToBinary.convertIncremental(modelsDir, buildDir, boundsFile, stampFile, "tool-v2");
    assertEquals(new ConvertToBinary.Stats(1, 0, 0), s8);
  }
}
