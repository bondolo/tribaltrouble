package com.oddlabs.tt.base.geom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.AnimationInfo;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link GeometryBounds}.
@NullMarked
final class GeometryBoundsTest {

  private static GeometryBounds loadJson(String json) throws IOException {
    return GeometryBounds.load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "test.json");
  }

  @Test
  void loadsSyntheticManifestAndEnforcesImmutability() throws IOException {
    GeometryBounds registry =
        loadJson(
            """
            {
              "version": 1,
              "models": {
                "vikings/warrior": {
                  "animations": [
                    {
                      "name": "idle",
                      "type": "LOOP",
                      "wpc": 1.0,
                      "min": [-1.5, -1.5, -0.25],
                      "max": [1.5, 1.5, 2.5]
                    },
                    {
                      "name": "attack",
                      "type": "PLAIN",
                      "wpc": 2.0,
                      "min": [-2.25, -2.25, 0.0],
                      "max": [2.25, 2.25, 3.0]
                    }
                  ]
                }
              }
            }
            """);

    var model = registry.model("vikings/warrior");
    assertEquals(2, model.animations().size());
    assertEquals("idle", model.animations().get(0).name());
    assertEquals(AnimationInfo.AnimationType.LOOP, model.animations().get(0).type());
    assertEquals(1.0f, model.animations().get(0).wpc());
    assertEquals(new FixedBounds(-1.5f, 1.5f, -1.5f, 1.5f, -0.25f, 2.5f), registry.firstBounds("vikings/warrior"));
    assertEquals(new FixedBounds(-2.25f, 2.25f, -2.25f, 2.25f, 0.0f, 3.0f), model.bounds().get(1));

    var boundsList = registry.bounds("vikings/warrior");
    assertThrows(UnsupportedOperationException.class, () -> boundsList.add(FixedBounds.EMPTY));
    assertThrows(UnsupportedOperationException.class, () -> boundsList.set(0, FixedBounds.EMPTY));
    assertThrows(UnsupportedOperationException.class, () -> model.animations().clear());
    assertThrows(UnsupportedOperationException.class, () -> registry.modelIds().add("fake/model"));
  }

  @Test
  void rejectsMissingOrBlankModelIdsAndMissingResources() throws IOException {
    GeometryBounds registry =
        loadJson(
            """
            {
              "version": 1,
              "models": {
                "misc/chicken": {
                  "animations": [
                    {
                      "name": "idle",
                      "type": "LOOP",
                      "wpc": 1.0,
                      "min": [-0.5, -0.5, 0.0],
                      "max": [0.5, 0.5, 1.0]
                    }
                  ]
                }
              }
            }
            """);

    assertThrows(IllegalArgumentException.class, () -> registry.model(""));
    assertThrows(IllegalArgumentException.class, () -> registry.model("   "));
    var missing = assertThrows(IllegalArgumentException.class, () -> registry.model("misc/does_not_exist"));
    assertTrue(missing.getMessage().contains("misc/does_not_exist"));
    assertThrows(IOException.class, () -> GeometryBounds.loadFromResource("/data/does-not-exist.json"));
  }

  @Test
  void defaultManifestLoadsFromDataVariantWithExpectedLogicalIds() throws IOException {
    GeometryBounds bounds = GeometryBounds.load();
    assertNotSame(bounds, GeometryBounds.load());
    List<String> requiredIds =
        List.of(
            "vikings/quarters/built",
            "vikings/quarters/halfbuilt",
            "vikings/quarters/start",
            "vikings/armory/built",
            "vikings/armory/halfbuilt",
            "vikings/armory/start",
            "vikings/tower/built",
            "vikings/tower/halfbuilt",
            "vikings/tower/start",
            "natives/quarters/built",
            "natives/quarters/halfbuilt",
            "natives/quarters/start",
            "natives/armory/built",
            "natives/armory/halfbuilt",
            "natives/armory/start",
            "natives/tower/built",
            "natives/tower/halfbuilt",
            "natives/tower/start",
            "vikings/warrior",
            "vikings/peon",
            "vikings/chieftain",
            "natives/warrior",
            "natives/peon",
            "natives/chieftain",
            "misc/chicken",
            "misc/rock_1",
            "misc/rock_2",
            "misc/rock_3",
            "misc/rock_4",
            "misc/rock_5",
            "misc/jungle_tree_trunk",
            "misc/jungle_tree_crown",
            "misc/palm_trunk",
            "misc/palm_crown",
            "misc/oak_tree_trunk",
            "misc/oak_tree_crown",
            "misc/pine_tree_trunk",
            "misc/pine_tree_crown");
    for (String id : requiredIds) {
      FixedBounds first = bounds.firstBounds(id);
      assertTrue(first.isValid(), "Invalid bounds for " + id);
      assertEquals(-first.minX(), first.maxX(), 1e-6f, "Expected symmetric X for " + id);
      assertEquals(-first.minY(), first.maxY(), 1e-6f, "Expected symmetric Y for " + id);
      assertEquals(first.maxX(), first.maxY(), 1e-6f, "Expected XY-maximized bounds for " + id);
    }
  }
}
