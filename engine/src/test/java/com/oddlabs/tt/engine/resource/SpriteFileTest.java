package com.oddlabs.tt.engine.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link SpriteFile} equality semantics and {@link SpriteFileFactory}.
@NullMarked
final class SpriteFileTest {

  private static GeometryBounds.ModelBounds modelBoundsWithMaxX(float maxX) {
    var bounds = new FixedBounds(-maxX, maxX, -maxX, maxX, 0f, 1f);
    var anim = new GeometryBounds.AnimationBounds("idle", AnimationInfo.AnimationType.LOOP, 1.0f, bounds);
    return new GeometryBounds.ModelBounds(List.of(anim));
  }

  @Test
  void equalsDistinguishesModelBoundsForSameLogicalId() {
    GeometryBounds.ModelBounds boundsA1 = modelBoundsWithMaxX(1.0f);
    GeometryBounds.ModelBounds boundsA2 = modelBoundsWithMaxX(1.0f);
    GeometryBounds.ModelBounds boundsB = modelBoundsWithMaxX(2.0f);

    SpriteFile fileA1 = new SpriteFile("test/sprite", boundsA1, 0, true, true, true, false);
    SpriteFile fileA2 = new SpriteFile("test/sprite", boundsA2, 0, true, true, true, false);
    SpriteFile fileB = new SpriteFile("test/sprite", boundsB, 0, true, true, true, false);

    assertEquals(fileA1, fileA2);
    assertNotEquals(fileA1, fileB);
  }

  @Test
  void factoryResolvesBoundsFromRegistry() throws IOException {
    String json =
        """
        {
          "version": 1,
          "models": {
            "test/sprite": {
              "animations": [
                {
                  "name": "idle",
                  "type": "LOOP",
                  "wpc": 1.0,
                  "min": [-1.5, -1.5, 0.0],
                  "max": [1.5, 1.5, 1.0]
                }
              ]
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
}
