package com.oddlabs.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.StreamCorruptedException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Tests for {@link FontInfo} binary asset serialization.
@NullMarked
final class FontInfoTest {

  @Test
  void saveAndLoadRoundTripPreservesMetricsAndGlyphQuads(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("test.font");
    Quad glyphA = new Quad(0.0f, 0.125f, 0.25f, 0.5f, 12, 18);
    Quad glyphSpace = new Quad(0.5f, 0.625f, 0.75f, 0.875f, 6, 18);
    FontInfo original = new FontInfo("fonts/test_atlas.tex", Map.of("A", glyphA, " ", glyphSpace), 2, 3, 20, 15, 5);

    original.saveToFile(file);
    FontInfo loaded = FontInfo.loadFromFile(file.toUri().toURL());

    assertEquals("fonts/test_atlas.tex", loaded.getTextureName());
    assertEquals(2, loaded.getBorderX());
    assertEquals(3, loaded.getBorderY());
    assertEquals(20, loaded.getHeight());
    assertEquals(15, loaded.getMaxAscension());
    assertEquals(5, loaded.getMaxDescension());
    assertEquals(2, loaded.getKeyMap().size());

    Quad loadedA = loaded.getKeyMap().get("A");
    assertNotNull(loadedA);
    assertEquals(0.0f, loadedA.getU1());
    assertEquals(0.125f, loadedA.getV1());
    assertEquals(0.25f, loadedA.getU2());
    assertEquals(0.5f, loadedA.getV2());
    assertEquals(12, loadedA.getWidth());
    assertEquals(18, loadedA.getHeight());

    Quad loadedSpace = loaded.getKeyMap().get(" ");
    assertNotNull(loadedSpace);
    assertEquals(0.5f, loadedSpace.getU1());
    assertEquals(0.625f, loadedSpace.getV1());
    assertEquals(0.75f, loadedSpace.getU2());
    assertEquals(0.875f, loadedSpace.getV2());
    assertEquals(6, loadedSpace.getWidth());
    assertEquals(18, loadedSpace.getHeight());
  }

  @Test
  void loadCorruptFileThrowsUncheckedIOException(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("corrupt.font");
    Files.write(file, new byte[] {0x00, 0x01, 0x02, 0x03});

    UncheckedIOException error =
        assertThrows(UncheckedIOException.class, () -> FontInfo.loadFromFile(file.toUri().toURL()));
    assertInstanceOf(StreamCorruptedException.class, error.getCause());
  }

  @Test
  void loadMissingFileThrowsUncheckedIOException(@TempDir Path tempDir) throws IOException {
    Path missing = tempDir.resolve("missing.font");

    UncheckedIOException error =
        assertThrows(UncheckedIOException.class, () -> FontInfo.loadFromFile(missing.toUri().toURL()));
    assertInstanceOf(IOException.class, error.getCause());
  }
}
