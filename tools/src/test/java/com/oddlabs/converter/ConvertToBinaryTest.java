package com.oddlabs.converter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link ConvertToBinary} binary/glTF sprite compilation and `geometry-bounds.json` v2 generation.
@NullMarked
final class ConvertToBinaryTest {

  private static final String GEOMETRY_DTD =
      """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <!DOCTYPE geometry [
        <!ELEMENT geometry (group+)>
        <!ELEMENT group (sprite*)*>
        <!ELEMENT sprite (skeleton?, model, animation*)>
        <!ELEMENT animation (#PCDATA)>
        <!ELEMENT model (#PCDATA | texture)*>
        <!ELEMENT skeleton (#PCDATA)>
        <!ELEMENT texture EMPTY>
        <!ATTLIST sprite name CDATA #REQUIRED>
        <!ATTLIST sprite scale CDATA #IMPLIED>
        <!ATTLIST group name CDATA #REQUIRED>
        <!ATTLIST model r CDATA #REQUIRED>
        <!ATTLIST model g CDATA #REQUIRED>
        <!ATTLIST model b CDATA #REQUIRED>
        <!ATTLIST animation name CDATA #REQUIRED>
        <!ATTLIST animation wpc CDATA #REQUIRED>
        <!ATTLIST animation type CDATA #REQUIRED>
        <!ATTLIST texture name CDATA #REQUIRED>
        <!ATTLIST texture team CDATA #IMPLIED>
      ]>
      """;

  private static final String MESH_DTD =
      """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <!DOCTYPE mesh [
        <!ELEMENT mesh (polygons, skeleton?)>
        <!ELEMENT polygons (polygon+)>
        <!ELEMENT polygon (vertex, vertex, vertex)>
        <!ELEMENT vertex (skin+)>
        <!ELEMENT skin EMPTY>
        <!ATTLIST vertex x CDATA #REQUIRED>
        <!ATTLIST vertex y CDATA #REQUIRED>
        <!ATTLIST vertex z CDATA #REQUIRED>
        <!ATTLIST vertex r CDATA #REQUIRED>
        <!ATTLIST vertex g CDATA #REQUIRED>
        <!ATTLIST vertex b CDATA #REQUIRED>
        <!ATTLIST vertex a CDATA #REQUIRED>
        <!ATTLIST vertex nx CDATA #REQUIRED>
        <!ATTLIST vertex ny CDATA #REQUIRED>
        <!ATTLIST vertex nz CDATA #REQUIRED>
        <!ATTLIST vertex u CDATA #REQUIRED>
        <!ATTLIST vertex v CDATA #REQUIRED>
        <!ATTLIST skin bone CDATA #REQUIRED>
        <!ATTLIST skin weight CDATA #REQUIRED>
      ]>
      """;

  private static final String SKELETON_XML =
      """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      <!DOCTYPE skeleton [
        <!ELEMENT skeleton (bones, init_pose)>
        <!ELEMENT bones (bone+)>
        <!ELEMENT init_pose (transform+)>
        <!ELEMENT bone EMPTY>
        <!ELEMENT transform EMPTY>
        <!ATTLIST transform name CDATA #REQUIRED>
        <!ATTLIST transform m00 CDATA #REQUIRED>
        <!ATTLIST transform m01 CDATA #REQUIRED>
        <!ATTLIST transform m02 CDATA #REQUIRED>
        <!ATTLIST transform m03 CDATA #REQUIRED>
        <!ATTLIST transform m10 CDATA #REQUIRED>
        <!ATTLIST transform m11 CDATA #REQUIRED>
        <!ATTLIST transform m12 CDATA #REQUIRED>
        <!ATTLIST transform m13 CDATA #REQUIRED>
        <!ATTLIST transform m20 CDATA #REQUIRED>
        <!ATTLIST transform m21 CDATA #REQUIRED>
        <!ATTLIST transform m22 CDATA #REQUIRED>
        <!ATTLIST transform m23 CDATA #REQUIRED>
        <!ATTLIST transform m30 CDATA #REQUIRED>
        <!ATTLIST transform m31 CDATA #REQUIRED>
        <!ATTLIST transform m32 CDATA #REQUIRED>
        <!ATTLIST transform m33 CDATA #REQUIRED>
        <!ATTLIST bone name CDATA #REQUIRED>
        <!ATTLIST bone parent CDATA #REQUIRED>
      ]>
      <skeleton>
        <bones>
          <bone name="root" parent="none"/>
        </bones>
        <init_pose>
          <transform name="root" m00="1" m01="0" m02="0" m03="0" m10="0" m11="1" m12="0" m13="0" m20="0" m21="0" m22="1" m23="0" m30="0" m31="0" m32="0" m33="1"/>
        </init_pose>
      </skeleton>
      """;

  private static String animationXml(float tx, float ty, float tz) {
    return """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <!DOCTYPE animation [
      <!ELEMENT animation (frame+)>
      <!ELEMENT frame (transform+)>
      <!ELEMENT transform EMPTY>
      <!ATTLIST frame index CDATA #REQUIRED>
      <!ATTLIST transform name CDATA #REQUIRED>
      <!ATTLIST transform m00 CDATA #REQUIRED>
      <!ATTLIST transform m01 CDATA #REQUIRED>
      <!ATTLIST transform m02 CDATA #REQUIRED>
      <!ATTLIST transform m03 CDATA #REQUIRED>
      <!ATTLIST transform m10 CDATA #REQUIRED>
      <!ATTLIST transform m11 CDATA #REQUIRED>
      <!ATTLIST transform m12 CDATA #REQUIRED>
      <!ATTLIST transform m13 CDATA #REQUIRED>
      <!ATTLIST transform m20 CDATA #REQUIRED>
      <!ATTLIST transform m21 CDATA #REQUIRED>
      <!ATTLIST transform m22 CDATA #REQUIRED>
      <!ATTLIST transform m23 CDATA #REQUIRED>
      <!ATTLIST transform m30 CDATA #REQUIRED>
      <!ATTLIST transform m31 CDATA #REQUIRED>
      <!ATTLIST transform m32 CDATA #REQUIRED>
      <!ATTLIST transform m33 CDATA #REQUIRED>
    ]>
    <animation>
      <frame index="0">
        <transform name="root" m00="1" m01="0" m02="0" m03="0" m10="0" m11="1" m12="0" m13="0" m20="0" m21="0" m22="1" m23="0" m30="%s" m31="%s" m32="%s" m33="1"/>
      </frame>
    </animation>
    """
        .formatted(tx, ty, tz);
  }

  private static String triangleMeshXml(String boneName) {
    return MESH_DTD
        + """
        <mesh>
          <polygons>
            <polygon>
              <vertex x="-3" y="0" z="-0.5" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="0">
                <skin bone="%s" weight="1"/>
              </vertex>
              <vertex x="1" y="4" z="2.5" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="1" v="0">
                <skin bone="%s" weight="1"/>
              </vertex>
              <vertex x="0" y="-1" z="1" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="1">
                <skin bone="%s" weight="1"/>
              </vertex>
            </polygon>
          </polygons>
        </mesh>
        """
            .formatted(boneName, boneName, boneName);
  }

  private static Object[] readSprite(Path file) throws IOException, ClassNotFoundException {
    try (var in = new ObjectInputStream(Files.newInputStream(file))) {
      return (Object[]) in.readObject();
    }
  }

  @Test
  void convertsStaticAndSkeletalSpritesAndEmitsBoundsManifest(@TempDir Path tempDir) throws Exception {
    Path srcDir = tempDir.resolve("src");
    Path buildDir = tempDir.resolve("bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Files.createDirectories(srcDir);

    Files.writeString(srcDir.resolve("static_mesh.xml"), triangleMeshXml("dummy_bone"));
    Files.writeString(srcDir.resolve("skel_mesh.xml"), triangleMeshXml("root"));
    Files.writeString(srcDir.resolve("skel.xml"), SKELETON_XML);
    Files.writeString(srcDir.resolve("idle.xml"), animationXml(0f, 0f, 0f));
    Files.writeString(srcDir.resolve("attack.xml"), animationXml(5f, 0f, 1f));
    Files.writeString(
        srcDir.resolve("geometry.xml"),
        GEOMETRY_DTD
            + """
            <geometry>
              <group name="vikings">
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">
                    static_mesh.xml
                    <texture name="tex"/>
                  </model>
                </sprite>
                <sprite name="warrior">
                  <skeleton>skel.xml</skeleton>
                  <model r="90" g="60" b="30">
                    skel_mesh.xml
                    <texture name="tex"/>
                  </model>
                  <animation name="idle" wpc="1" type="loop">idle.xml</animation>
                  <animation name="attack" wpc="2.5" type="plain">attack.xml</animation>
                </sprite>
              </group>
            </geometry>
            """);

    ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, buildDir, boundsFile);

    Path builtStatic = buildDir.resolve("vikings/quarters/built.binsprite");
    Path builtWarrior = buildDir.resolve("vikings/warrior.binsprite");
    assertTrue(Files.exists(builtStatic));
    assertTrue(Files.exists(builtWarrior));
    assertTrue(Files.exists(boundsFile));

    Object[] staticSlots = readSprite(builtStatic);
    assertEquals(3, staticSlots.length);
    assertTrue(staticSlots[0] instanceof SpriteInfo);
    assertTrue(staticSlots[1] instanceof AnimationInfo[]);
    assertNull(staticSlots[2]);

    Object[] warriorSlots = readSprite(builtWarrior);
    assertEquals(3, warriorSlots.length);
    assertTrue(warriorSlots[2] instanceof SkeletonData);

    GeometryBoundsManifest manifest;
    try (var in = Files.newInputStream(boundsFile)) {
      manifest = GeometryBoundsCodec.read(in, boundsFile.toString());
    }
    assertEquals(GeometryBoundsManifest.FORMAT_VERSION, manifest.version());
    assertEquals(List.of("vikings/quarters/built", "vikings/warrior"), List.copyOf(manifest.models().keySet()));

    float expectedStaticRadius = (float) Math.sqrt(3f * 3f + 4f * 4f);
    var staticModel = manifest.models().get("vikings/quarters/built");
    assertTrue(staticModel.animations().isEmpty(), "Static sprites must not emit synthetic identity animations");
    assertEquals(List.of(-expectedStaticRadius, -expectedStaticRadius, -0.5f), staticModel.min());
    assertEquals(List.of(expectedStaticRadius, expectedStaticRadius, 2.5f), staticModel.max());

    var warriorModel = manifest.models().get("vikings/warrior");
    assertEquals(List.of(-expectedStaticRadius, -expectedStaticRadius, -0.5f), warriorModel.min());
    assertEquals(List.of(expectedStaticRadius, expectedStaticRadius, 2.5f), warriorModel.max());

    var warriorAnims = warriorModel.animations();
    assertEquals(2, warriorAnims.size());
    var idleAnim = warriorAnims.get("idle");
    assertNotNull(idleAnim);
    assertEquals(GeometryBoundsManifest.PlaybackType.LOOP, idleAnim.type());
    assertEquals(1f, idleAnim.wpc());
    assertEquals(List.of(-expectedStaticRadius, -expectedStaticRadius, -0.5f), idleAnim.min());
    assertEquals(List.of(expectedStaticRadius, expectedStaticRadius, 2.5f), idleAnim.max());

    // Translated by (+5, 0, +1): x in [2, 6], y in [-1, 4], z in [0.5, 3.5].
    float expectedAttackRadius = (float) Math.sqrt(6f * 6f + 4f * 4f);
    var attackAnim = warriorAnims.get("attack");
    assertNotNull(attackAnim);
    assertEquals(GeometryBoundsManifest.PlaybackType.PLAIN, attackAnim.type());
    assertEquals(2.5f, attackAnim.wpc());
    assertEquals(List.of(-expectedAttackRadius, -expectedAttackRadius, 0.5f), attackAnim.min());
    assertEquals(List.of(expectedAttackRadius, expectedAttackRadius, 3.5f), attackAnim.max());
  }

  @Test
  void rejectsDuplicateLogicalModelIds(@TempDir Path tempDir) throws IOException {
    Path srcDir = tempDir.resolve("src");
    Path buildDir = tempDir.resolve("bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Files.createDirectories(srcDir);

    Files.writeString(srcDir.resolve("static_mesh.xml"), triangleMeshXml("dummy_bone"));
    Files.writeString(
        srcDir.resolve("geometry.xml"),
        GEOMETRY_DTD
            + """
            <geometry>
              <group name="vikings">
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">static_mesh.xml</model>
                </sprite>
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">static_mesh.xml</model>
                </sprite>
              </group>
            </geometry>
            """);

    var error =
        assertThrows(
            IllegalArgumentException.class,
            () -> ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, buildDir, boundsFile));
    assertTrue(error.getMessage().contains("vikings/quarters/built"));
  }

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
  void compilesSeparateGltfAndGlbWhileKeepingXmlAuthoritative(@TempDir Path tempDir) throws Exception {
    Path srcDir = tempDir.resolve("geometry");
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Files.createDirectories(srcDir);

    Files.writeString(srcDir.resolve("static_mesh.xml"), triangleMeshXml("dummy_bone"));
    Files.writeString(
        srcDir.resolve("geometry.xml"),
        GEOMETRY_DTD
            + """
            <geometry>
              <group name="vikings">
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">
                    static_mesh.xml
                    <texture name="viking_buildings_hi"/>
                  </model>
                </sprite>
              </group>
            </geometry>
            """);

    // 1. Coexisting sprite as multi-file .gltf + .bin (shifted by +5e-4 within 2e-3 tolerance)
    Path dualGltfDir = modelsDir.resolve("vikings/quarters");
    Files.createDirectories(dualGltfDir);
    Files.write(dualGltfDir.resolve("built.bin"), buildStaticBin(-0.5005f, 2.5005f, 0.0f));
    Files.writeString(dualGltfDir.resolve("built.gltf"), staticGltfJson("\"uri\": \"built.bin\", "));

    // 2. GLB-only sprite (not in geometry.xml)
    Path glbOnly = modelsDir.resolve("natives/totem_new.glb");
    Files.createDirectories(glbOnly.getParent());
    Files.write(glbOnly, buildStaticGlb(0.0f, 3.0f, 0.0f));

    ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile);

    assertTrue(Files.exists(buildDir.resolve("vikings/quarters/built.binsprite")));
    Path runtimeDualGlb = buildDir.resolve("vikings/quarters/built.glb");
    assertTrue(Files.exists(runtimeDualGlb), "Multi-file .gltf + .bin must compile to a runtime .glb");
    assertEquals(3, GltfLoader.read(runtimeDualGlb).vertexCount());
    assertTrue(Files.exists(buildDir.resolve("natives/totem_new.glb")));

    GeometryBoundsManifest manifest;
    try (var in = Files.newInputStream(boundsFile)) {
      manifest = GeometryBoundsCodec.read(in, boundsFile.toString());
    }
    assertEquals(List.of("natives/totem_new", "vikings/quarters/built"), List.copyOf(manifest.models().keySet()));

    // Confirm XML entry remained bit-exactly authoritative (-0.5f / 2.5f rather than -0.5005f / 2.5005f)
    var dualModel = manifest.models().get("vikings/quarters/built");
    assertEquals(-0.5f, dualModel.min().get(2));
    assertEquals(2.5f, dualModel.max().get(2));
    assertTrue(dualModel.animations().isEmpty());

    // Confirm GLB-only entry emitted valid static bounds with empty animations map
    var glbOnlyModel = manifest.models().get("natives/totem_new");
    assertEquals(0.0f, glbOnlyModel.min().get(2));
    assertEquals(3.0f, glbOnlyModel.max().get(2));
    assertTrue(glbOnlyModel.animations().isEmpty());
  }

  @Test
  void rejectsDivergentDualFormatGlbBoundsDuplicateFormatsAndInvalidLogicalIds(@TempDir Path tempDir) throws Exception {
    Path srcDir = tempDir.resolve("geometry");
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Files.createDirectories(srcDir);

    Files.writeString(srcDir.resolve("static_mesh.xml"), triangleMeshXml("dummy_bone"));
    Files.writeString(
        srcDir.resolve("geometry.xml"),
        GEOMETRY_DTD
            + """
            <geometry>
              <group name="vikings">
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">static_mesh.xml</model>
                </sprite>
              </group>
            </geometry>
            """);

    // Divergent Z bound (+0.25 > 2e-3 tolerance) must fail the build
    Path divergentGlb = modelsDir.resolve("vikings/quarters/built.glb");
    Files.createDirectories(divergentGlb.getParent());
    Files.write(divergentGlb, buildStaticGlb(-0.5f, 2.75f, 0.0f));

    IOException mismatch =
        assertThrows(
            IOException.class,
            () -> ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile));
    assertTrue(mismatch.getMessage().contains("vikings/quarters/built"));

    // Ambiguous coexisting built.glb + built.gltf for same logical ID must be rejected
    Files.write(divergentGlb, buildStaticGlb(-0.5f, 2.5f, 0.0f));
    Files.write(divergentGlb.getParent().resolve("built.bin"), buildStaticBin(-0.5f, 2.5f, 0.0f));
    Files.writeString(divergentGlb.getParent().resolve("built.gltf"), staticGltfJson("\"uri\": \"built.bin\", "));
    assertThrows(
        IllegalArgumentException.class,
        () -> ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile));

    Files.delete(divergentGlb);
    Files.delete(divergentGlb.getParent().resolve("built.gltf"));
    Files.delete(divergentGlb.getParent().resolve("built.bin"));

    // Top-level file without <group>/<sprite> segment must be rejected as an invalid logical ID
    Files.write(modelsDir.resolve("orphan.glb"), buildStaticGlb(-0.5f, 2.5f, 0.0f));
    assertThrows(
        IllegalArgumentException.class,
        () -> ConvertToBinary.convert(Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile));
  }

  @Test
  void incrementalStampRebuildsOnlyChangedOrMissingModelsAndSupportsPureGltfMode(@TempDir Path tempDir)
      throws Exception {
    Path srcDir = tempDir.resolve("geometry");
    Path modelsDir = tempDir.resolve("models");
    Path buildDir = tempDir.resolve("geometry_bin");
    Path boundsFile = tempDir.resolve("data/geometry-bounds.json");
    Path stampFile = tempDir.resolve("stamps/geometry.sha256");
    Files.createDirectories(srcDir);

    Files.writeString(srcDir.resolve("static_mesh.xml"), triangleMeshXml("dummy_bone"));
    Files.writeString(
        srcDir.resolve("geometry.xml"),
        GEOMETRY_DTD
            + """
            <geometry>
              <group name="vikings">
                <sprite name="quarters/built">
                  <model r="90" g="60" b="30">static_mesh.xml</model>
                </sprite>
              </group>
            </geometry>
            """);

    Path sepDir = modelsDir.resolve("natives");
    Files.createDirectories(sepDir);
    Path sepBin = sepDir.resolve("totem_sep.bin");
    Files.write(sepBin, buildStaticBin(0.0f, 3.0f, 0.0f));
    Files.writeString(sepDir.resolve("totem_sep.gltf"), staticGltfJson("\"uri\": \"totem_sep.bin\", "));

    Path glbFile = modelsDir.resolve("misc/rock_new.glb");
    Files.createDirectories(glbFile.getParent());
    Files.write(glbFile, buildStaticGlb(0.0f, 2.0f, 0.0f));

    // 1. Initial full build compiles all 3 sprites
    ConvertToBinary.Stats run1 =
        ConvertToBinary.convertIncremental(
            Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(1, 0, 2, 0, 0), run1);

    // 2. Unchanged second run hits cache across all 3 sprites
    ConvertToBinary.Stats run2 =
        ConvertToBinary.convertIncremental(
            Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(0, 1, 0, 2, 0), run2);

    // 3. Modifying external .bin referenced by totem_sep.gltf recompiles ONLY totem_sep
    Files.write(sepBin, buildStaticBin(0.0f, 4.25f, 0.0f));
    ConvertToBinary.Stats run3 =
        ConvertToBinary.convertIncremental(
            Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(0, 1, 1, 1, 0), run3);
    try (var in = Files.newInputStream(boundsFile)) {
      GeometryBoundsManifest m3 = GeometryBoundsCodec.read(in, boundsFile.toString());
      assertEquals(4.25f, m3.models().get("natives/totem_sep").max().get(2));
    }

    // 4. Deleting one output .binsprite recompiles ONLY that missing .binsprite
    Files.delete(buildDir.resolve("vikings/quarters/built.binsprite"));
    ConvertToBinary.Stats run4 =
        ConvertToBinary.convertIncremental(
            Path.of("geometry.xml"), srcDir, modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(1, 0, 0, 2, 0), run4);
    assertTrue(Files.isRegularFile(buildDir.resolve("vikings/quarters/built.binsprite")));

    // 5. Pure glTF-only mode (xmlFile=null, srcDir=null) prunes the legacy .binsprite and keeps glTF cached!
    Files.delete(glbFile);
    ConvertToBinary.Stats run5 =
        ConvertToBinary.convertIncremental(null, null, modelsDir, buildDir, boundsFile, stampFile, "tool-v1");
    assertEquals(new ConvertToBinary.Stats(0, 0, 0, 1, 2), run5);
    assertTrue(Files.isRegularFile(buildDir.resolve("natives/totem_sep.glb")));
    org.junit.jupiter.api.Assertions.assertFalse(Files.exists(buildDir.resolve("vikings/quarters/built.binsprite")));
    org.junit.jupiter.api.Assertions.assertFalse(Files.exists(buildDir.resolve("misc/rock_new.glb")));
  }
}
