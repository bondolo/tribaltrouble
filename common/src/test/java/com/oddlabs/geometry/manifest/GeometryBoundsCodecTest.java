package com.oddlabs.geometry.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.AnimationInfo;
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
      String name, AnimationInfo.AnimationType type, float wpc, List<Float> min, List<Float> max) {
    var anim = new GeometryBoundsManifest.AnimationBoundsEntry(name, type, wpc, min, max);
    return new GeometryBoundsManifest(
        GeometryBoundsManifest.FORMAT_VERSION,
        Map.of("vikings/warrior", new GeometryBoundsManifest.ModelBoundsEntry(List.of(anim))));
  }

  private static void assertBitExact(float expected, float actual) {
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  @Test
  void roundTripPreservesBitExactFloatsAndMetadata() throws IOException {
    var idle =
        new GeometryBoundsManifest.AnimationBoundsEntry(
            "idle",
            AnimationInfo.AnimationType.LOOP,
            1.0f,
            List.of(-1.3711234f, -1.3711234f, -0.00031415f),
            List.of(1.3711234f, 1.3711234f, 2.313179f));
    var attack =
        new GeometryBoundsManifest.AnimationBoundsEntry(
            "attack",
            AnimationInfo.AnimationType.PLAIN,
            3.85f,
            List.of(-2.3132005f, -2.3132005f, 0.0f),
            List.of(2.3132005f, 2.3132005f, 1e-6f));

    Map<String, GeometryBoundsManifest.ModelBoundsEntry> unsorted = new LinkedHashMap<>();
    unsorted.put("vikings/warrior", new GeometryBoundsManifest.ModelBoundsEntry(List.of(idle, attack)));
    unsorted.put(
        "misc/chicken",
        new GeometryBoundsManifest.ModelBoundsEntry(
            List.of(
                new GeometryBoundsManifest.AnimationBoundsEntry(
                    "fly",
                    AnimationInfo.AnimationType.LOOP,
                    8.0f,
                    List.of(-0.75f, -0.75f, -0.25f),
                    List.of(0.75f, 0.75f, 1.5f)))));
    var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, unsorted);

    var out = new ByteArrayOutputStream();
    GeometryBoundsCodec.write(out, manifest);
    String json = out.toString(StandardCharsets.UTF_8);

    // Keys must be serialized in deterministic alphabetical order.
    assertTrue(json.indexOf("\"misc/chicken\"") < json.indexOf("\"vikings/warrior\""));

    var decoded = GeometryBoundsCodec.read(new ByteArrayInputStream(out.toByteArray()), "roundtrip.json");
    assertEquals(GeometryBoundsManifest.FORMAT_VERSION, decoded.version());
    assertEquals(List.of("misc/chicken", "vikings/warrior"), List.copyOf(decoded.models().keySet()));

    var decodedAnims = decoded.models().get("vikings/warrior").animations();
    assertEquals(2, decodedAnims.size());
    assertEquals("idle", decodedAnims.get(0).name());
    assertEquals(AnimationInfo.AnimationType.LOOP, decodedAnims.get(0).type());
    assertBitExact(idle.wpc(), decodedAnims.get(0).wpc());
    for (int i = 0; i < 3; i++) {
      assertBitExact(idle.min().get(i), decodedAnims.get(0).min().get(i));
      assertBitExact(idle.max().get(i), decodedAnims.get(0).max().get(i));
    }

    assertEquals("attack", decodedAnims.get(1).name());
    assertEquals(AnimationInfo.AnimationType.PLAIN, decodedAnims.get(1).type());
    assertBitExact(attack.wpc(), decodedAnims.get(1).wpc());
    for (int i = 0; i < 3; i++) {
      assertBitExact(attack.min().get(i), decodedAnims.get(1).min().get(i));
      assertBitExact(attack.max().get(i), decodedAnims.get(1).max().get(i));
    }
  }

  @Test
  void rejectsUnsupportedVersion() {
    var manifest =
        new GeometryBoundsManifest(
            2,
            Map.of(
                "vikings/quarters/built",
                new GeometryBoundsManifest.ModelBoundsEntry(
                    List.of(
                        new GeometryBoundsManifest.AnimationBoundsEntry(
                            "identity",
                            AnimationInfo.AnimationType.LOOP,
                            1f,
                            List.of(-1f, -1f, 0f),
                            List.of(1f, 1f, 2f))))));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(manifest, "bad-version.json"));
  }

  @Test
  void rejectsEmptyModelsAndBlankModelId() {
    var emptyModels = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, Map.of());
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(emptyModels, "empty-models.json"));

    var blankId =
        new GeometryBoundsManifest(
            GeometryBoundsManifest.FORMAT_VERSION,
            Map.of(
                "  ",
                new GeometryBoundsManifest.ModelBoundsEntry(
                    List.of(
                        new GeometryBoundsManifest.AnimationBoundsEntry(
                            "idle",
                            AnimationInfo.AnimationType.LOOP,
                            1f,
                            List.of(-1f, -1f, 0f),
                            List.of(1f, 1f, 1f))))));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(blankId, "blank-id.json"));

    var anim =
        new GeometryBoundsManifest.AnimationBoundsEntry(
            "idle", AnimationInfo.AnimationType.LOOP, 1f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f));
    for (String badId : List.of("/vikings/warrior", "vikings/warrior.binsprite", "warrior", "Vikings/Warrior")) {
      var manifest =
          new GeometryBoundsManifest(
              GeometryBoundsManifest.FORMAT_VERSION,
              Map.of(badId, new GeometryBoundsManifest.ModelBoundsEntry(List.of(anim))));
      assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(manifest, "bad-id.json"), badId);
    }
  }

  @Test
  void rejectsEmptyAnimationsAndBlankAnimationName() {
    var emptyAnims =
        new GeometryBoundsManifest(
            GeometryBoundsManifest.FORMAT_VERSION,
            Map.of("vikings/peon", new GeometryBoundsManifest.ModelBoundsEntry(List.of())));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(emptyAnims, "empty-anims.json"));

    var blankName =
        singleAnimManifest(" ", AnimationInfo.AnimationType.LOOP, 1f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f));
    assertThrows(IOException.class, () -> GeometryBoundsCodec.validate(blankName, "blank-name.json"));
  }

  @Test
  void rejectsInvalidWpcAndBounds() {
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, 0f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f)),
                "zero-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, -2f, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f)),
                "neg-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, Float.NaN, List.of(-1f, -1f, 0f), List.of(1f, 1f, 1f)),
                "nan-wpc.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, 1f, List.of(-1f, -1f), List.of(1f, 1f, 1f)),
                "short-min.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, 1f, List.of(-1f, -1f, 0f), List.of(1f, 1f)),
                "short-max.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle", AnimationInfo.AnimationType.LOOP, 1f, List.of(2f, -1f, 0f), List.of(1f, 1f, 1f)),
                "min-gt-max.json"));
    assertThrows(
        IOException.class,
        () ->
            GeometryBoundsCodec.validate(
                singleAnimManifest(
                    "idle",
                    AnimationInfo.AnimationType.LOOP,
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
          "version": 1,
          "extra": "ignored",
          "models": {
            "vikings/quarters/built": {
              "futureField": 123,
              "animations": [
                {
                  "name": "identity",
                  "type": "LOOP",
                  "wpc": 1.0,
                  "min": [-1.0, -1.0, 0.0],
                  "max": [1.0, 1.0, 2.0],
                  "note": "ignored"
                }
              ]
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
