package com.oddlabs.converter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link ConvertToBinary} binary sprite and `geometry-bounds.json` generation.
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

    // Binsprite now carries 3 slots (SpriteInfo, AnimationInfo[], SkeletonData), with bounds retired to JSON.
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
    assertEquals(List.of("vikings/quarters/built", "vikings/warrior"), List.copyOf(manifest.models().keySet()));

    float expectedStaticRadius = (float) Math.sqrt(3f * 3f + 4f * 4f);
    var staticAnim = manifest.models().get("vikings/quarters/built").animations().getFirst();
    assertEquals("identity", staticAnim.name());
    assertEquals(AnimationInfo.AnimationType.LOOP, staticAnim.type());
    assertEquals(1f, staticAnim.wpc());
    assertEquals(List.of(-expectedStaticRadius, -expectedStaticRadius, -0.5f), staticAnim.min());
    assertEquals(List.of(expectedStaticRadius, expectedStaticRadius, 2.5f), staticAnim.max());

    var warriorAnims = manifest.models().get("vikings/warrior").animations();
    assertEquals(2, warriorAnims.size());
    assertEquals("idle", warriorAnims.get(0).name());
    assertEquals(AnimationInfo.AnimationType.LOOP, warriorAnims.get(0).type());
    assertEquals(1f, warriorAnims.get(0).wpc());
    assertEquals(List.of(-expectedStaticRadius, -expectedStaticRadius, -0.5f), warriorAnims.get(0).min());
    assertEquals(List.of(expectedStaticRadius, expectedStaticRadius, 2.5f), warriorAnims.get(0).max());

    // Translated by (+5, 0, +1): x in [2, 6], y in [-1, 4], z in [0.5, 3.5].
    float expectedAttackRadius = (float) Math.sqrt(6f * 6f + 4f * 4f);
    assertEquals("attack", warriorAnims.get(1).name());
    assertEquals(AnimationInfo.AnimationType.PLAIN, warriorAnims.get(1).type());
    assertEquals(2.5f, warriorAnims.get(1).wpc());
    assertEquals(List.of(-expectedAttackRadius, -expectedAttackRadius, 0.5f), warriorAnims.get(1).min());
    assertEquals(List.of(expectedAttackRadius, expectedAttackRadius, 3.5f), warriorAnims.get(1).max());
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
}
