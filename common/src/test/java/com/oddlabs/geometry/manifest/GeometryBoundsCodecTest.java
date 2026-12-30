package com.oddlabs.geometry.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link GeometryBoundsCodec} and {@link GeometryBoundsManifest}.
@NullMarked
final class GeometryBoundsCodecTest {

  private static GeometryBoundsManifest singleAnimManifest(
      String name, GeometryBoundsManifest.PlaybackType type, float wpc, List<Float> min, List<Float> max) {
    var anim = new GeometryBoundsManifest.AnimationBoundsEntry(type, wpc, min, max);
    return new GeometryBoundsManifest(
        GeometryBoundsManifest.FORMAT_VERSION,
        Map.of("vikings/warrior", new GeometryBoundsManifest.ModelBoundsEntry(min, max, Map.of(name, anim))));
  }

  private static void assertBitExact(float expected, float actual) {
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  @Test
  void roundTripPreservesStaticModelsNamedAnimationsAndBitExactFloats() throws IOException {
    var idle =
        new GeometryBoundsManifest.AnimationBoundsEntry(
            GeometryBoundsManifest.PlaybackType.LOOP,
            1.0f,
            List.of(-1.3711234f, -1.3711234f, -0.00031415f),
            List.of(1.3711234f, 1.3711234f, 2.313179f));
    var attack =
        new GeometryBoundsManifest.AnimationBoundsEntry(
            GeometryBoundsManifest.PlaybackType.PLAIN,
            3.85f,
            List.of(-2.3132005f, -2.3132005f, 0.0f),
            List.of(2.3132005f, 2.3132005f, 1e-6f));

    Map<String, GeometryBoundsManifest.AnimationBoundsEntry> warriorAnims = new LinkedHashMap<>();
    warriorAnims.put("idle", idle);
    warriorAnims.put("attack", attack);

    Map<String, GeometryBoundsManifest.ModelBoundsEntry> unsorted = new LinkedHashMap<>();
    unsorted.put("vikings/warrior", new GeometryBoundsManifest.ModelBoundsEntry(idle.min(), idle.max(), warriorAnims));
    unsorted.put(
        "vikings/quarters/built",
        new GeometryBoundsManifest.ModelBoundsEntry(List.of(-4.5f, -4.5f, 0.0f), List.of(4.5f, 4.5f, 6.0f), Map.of()));
    var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, unsorted);

    var out = new ByteArrayOutputStream();
    GeometryBoundsCodec.write(out, manifest);
    String json = out.toString(StandardCharsets.UTF_8);

    // Model and animation keys must be serialized in deterministic alphabetical order.
    assertTrue(json.indexOf("\"vikings/quarters/built\"") < json.indexOf("\"vikings/warrior\""));
    assertTrue(json.indexOf("\"attack\"") < json.indexOf("\"idle\""));

    var decoded = GeometryBoundsCodec.read(new ByteArrayInputStream(out.toByteArray()), "roundtrip.json");
    assertEquals(GeometryBoundsManifest.FORMAT_VERSION, decoded.version());
    assertEquals(List.of("vikings/quarters/built", "vikings/warrior"), List.copyOf(decoded.models().keySet()));

    var staticModel = decoded.models().get("vikings/quarters/built");
    assertTrue(staticModel.animations().isEmpty());
    assertBitExact(-4.5f, staticModel.min().get(0));
    assertBitExact(6.0f, staticModel.max().get(2));

    var decodedWarrior = decoded.models().get("vikings/warrior");
    assertEquals(List.of("attack", "idle"), List.copyOf(decodedWarrior.animations().keySet()));
    var decodedIdle = decodedWarrior.animations().get("idle");
    assertEquals(GeometryBoundsManifest.PlaybackType.LOOP, decodedIdle.type());
    assertBitExact(idle.wpc(), decodedIdle.wpc());
    for (int i = 0; i < 3; i++) {
      assertBitExact(idle.min().get(i), decodedWarrior.min().get(i));
      assertBitExact(idle.max().get(i), decodedWarrior.max().get(i));
      assertBitExact(idle.min().get(i), decodedIdle.min().get(i));
      assertBitExact(idle.max().get(i), decodedIdle.max().get(i));
    }

    var decodedAttack = decodedWarrior.animations().get("attack");
    assertEquals(GeometryBoundsManifest.PlaybackType.PLAIN, decodedAttack.type());
    assertBitExact(attack.wpc(), decodedAttack.wpc());
    for (int i = 0; i < 3; i++) {
      assertBitExact(attack.min().get(i), decodedAttack.min().get(i));
      assertBitExact(attack.max().get(i), decodedAttack.max().get(i));
    }
  }

  @Test
  void rejectsUnsupportedVersion() {
    var manifest =
        new GeometryBoundsManifest(
            1,
            Map.of(
                "vikings/quarters/built",
                new GeometryBoundsManifest.ModelBoundsEntry(List.of(-1f, -1f, 0f), List.of(1f, 1f, 2f), Map.of())));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(manifest, "bad-version.json"));
  }

  @Test
  void rejectsEmptyModelsBlankIdsAndBlankAnimationNames() {
    var emptyModels = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, Map.of());
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(emptyModels, "empty-models.json"));

    var entry = new GeometryBoundsManifest.ModelBoundsEntry(List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f), Map.of());
    for (String badId : List.of("  ", "/vikings/warrior", "vikings/warrior.binsprite", "warrior", "Vikings/Warrior")) {
      var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, Map.of(badId, entry));
      assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(manifest, "bad-id.json"), badId);
    }

    var blankAnimName =
        singleAnimManifest(
            " ", GeometryBoundsManifest.PlaybackType.LOOP, 1f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(blankAnimName, "blank-name.json"));
  }

  @Test
  void rejectsInvalidWpcAndBounds() {
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", GeometryBoundsManifest.PlaybackType.LOOP, 0f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f)),
                "zero-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", GeometryBoundsManifest.PlaybackType.LOOP, -2f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f)),
                "neg-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle",
                    GeometryBoundsManifest.PlaybackType.LOOP,
                    Float.NaN,
                    List.of(-1f, -1f, 0f),
                    List.of(1f, 1f, 1f)),
                "nan-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                new GeometryBoundsManifest(
                    GeometryBoundsManifest.FORMAT_VERSION,
                    Map.of(
                        "vikings/peon",
                        new GeometryBoundsManifest.ModelBoundsEntry(List.of(-1f, -1f), List.of(1f, 1f, 1f), Map.of()))),
                "short-min.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                new GeometryBoundsManifest(
                    GeometryBoundsManifest.FORMAT_VERSION,
                    Map.of(
                        "vikings/peon",
                        new GeometryBoundsManifest.ModelBoundsEntry(
                            List.of(2f, -1f, 0f), List.of(1f, 1f, 1f), Map.of()))),
                "min-gt-max.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle",
                    GeometryBoundsManifest.PlaybackType.LOOP,
                    1f,
                    List.of(Float.NEGATIVE_INFINITY, -1f, 0f),
                    List.of(1f, 1f, 1f)),
                "inf-bound.json"));
  }

  @Test
  void rejectsMalformedJsonAndIgnoresUnknownFields() throws IOException {
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.read(
                new ByteArrayInputStream("{not json".getBytes(StandardCharsets.UTF_8)), "bad.json"));

    String jsonWithExtra =
        """
        {
          "version": 2,
          "extra": "ignored",
          "models": {
            "vikings/quarters/built": {
              "futureField": 123,
              "min": [-1.0, -1.0, 0.0],
              "max": [1.0, 1.0, 2.0],
              "animations": {}
            }
          }
        }
        """;
    var decoded =
        GeometryBoundsCodec.read(
            new ByteArrayInputStream(jsonWithExtra.getBytes(StandardCharsets.UTF_8)), "extra.json");
    assertTrue(decoded.models().containsKey("vikings/quarters/built"));
  }
}
