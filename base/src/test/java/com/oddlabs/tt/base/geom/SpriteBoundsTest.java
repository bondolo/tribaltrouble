package com.oddlabs.tt.base.geom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.geometry.BoundsData;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link SpriteBounds}.
@NullMarked
final class SpriteBoundsTest {

  private static Path writeSerializedSprite(Path tempDir, String fileName, Object[] payload) throws IOException {
    Path file = tempDir.resolve(fileName);
    try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file))) {
      out.writeObject(payload);
    }
    return file;
  }

  @Test
  void loadValidSerializedSpriteFileExtractsAndMaximizesXYBounds(@TempDir Path tempDir) throws IOException {
    BoundsData[] boundsData = {
      new BoundsData(-1f, 2f, -3f, 1.5f, 0.25f, 4.5f), new BoundsData(-0.5f, 0.25f, -0.1f, 0.75f, -1f, 2f)
    };
    Path file = writeSerializedSprite(tempDir, "test.binsprite", new Object[] {"mesh", "anims", "skel", boundsData});

    List<FixedBounds> boxes = SpriteBounds.load(file.toUri().toURL(), "test.binsprite");

    float firstRadius = (float) Math.hypot(2f, 3f);
    assertEquals(2, boxes.size());
    assertThrows(UnsupportedOperationException.class, () -> boxes.add(FixedBounds.EMPTY));
    assertEquals(-firstRadius, boxes.get(0).minX(), 1e-6f);
    assertEquals(firstRadius, boxes.get(0).maxX(), 1e-6f);
    assertEquals(-firstRadius, boxes.get(0).minY(), 1e-6f);
    assertEquals(firstRadius, boxes.get(0).maxY(), 1e-6f);
    assertEquals(0.25f, boxes.get(0).minZ(), 1e-6f);
    assertEquals(4.5f, boxes.get(0).maxZ(), 1e-6f);

    float secondRadius = (float) Math.hypot(0.5f, 0.75f);
    assertEquals(-secondRadius, boxes.get(1).minX(), 1e-6f);
    assertEquals(secondRadius, boxes.get(1).maxX(), 1e-6f);
    assertEquals(-secondRadius, boxes.get(1).minY(), 1e-6f);
    assertEquals(secondRadius, boxes.get(1).maxY(), 1e-6f);
    assertEquals(-1f, boxes.get(1).minZ(), 1e-6f);
    assertEquals(2f, boxes.get(1).maxZ(), 1e-6f);
  }

  @Test
  void loadMissingResourceThrowsHelpfulMessage() {
    NullPointerException error =
        assertThrows(NullPointerException.class, () -> SpriteBounds.load("/geometry/misc/does_not_exist.binsprite"));
    assertTrue(error.getMessage().contains("does_not_exist.binsprite"));
  }

  @Test
  void extractThrowsForMissingBoundsSlot() {
    IllegalStateException error =
        assertThrows(
            IllegalStateException.class, () -> SpriteBounds.extract(new Object[] {"a", "b", "c"}, "short.binsprite"));
    assertTrue(error.getMessage().contains("short.binsprite"));
  }

  @Test
  void extractThrowsForInvalidBoundsSlotType() {
    IllegalStateException error =
        assertThrows(
            IllegalStateException.class,
            () -> SpriteBounds.extract(new Object[] {"a", "b", "c", "wrong"}, "bad-type.binsprite"));
    assertTrue(error.getMessage().contains("bad-type.binsprite"));
  }

  @Test
  void loadThrowsForNullBoundsSlot(@TempDir Path tempDir) throws IOException {
    Object[] payload = new Object[4];
    payload[0] = "a";
    payload[1] = "b";
    payload[2] = "c";
    Path file = writeSerializedSprite(tempDir, "null-slot.binsprite", payload);

    IllegalStateException error =
        assertThrows(IllegalStateException.class, () -> SpriteBounds.load(file.toUri().toURL(), "null-slot.binsprite"));
    assertTrue(error.getMessage().contains("null-slot.binsprite"));
  }

  @Test
  void extractThrowsForEmptyBoundsArray() {
    IllegalStateException error =
        assertThrows(
            IllegalStateException.class,
            () -> SpriteBounds.extract(new Object[] {"a", "b", "c", new BoundsData[0]}, "empty.binsprite"));
    assertTrue(error.getMessage().contains("empty.binsprite"));
  }
}
