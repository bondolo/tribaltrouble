package com.oddlabs.imageutil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link Convert} CLI modes and `--files` pair-list parsing.
@NullMarked
final class ConvertTest {

  @Test
  void readPairsFileParsesValidEntriesAndSkipsBlankLines(@TempDir Path tempDir) throws IOException {
    Path pairs = tempDir.resolve("pairs.txt");
    Files.writeString(pairs, "\nsrc/a.png\tdst/a.dds\n   \nsrc/b.png\tdst/b.png\n", StandardCharsets.UTF_8);

    List<TextureProcessor.SourceTarget> parsed = Convert.readPairsFile(pairs);
    assertEquals(2, parsed.size());
    assertEquals(Path.of("src/a.png"), parsed.get(0).source());
    assertEquals(Path.of("dst/a.dds"), parsed.get(0).target());
    assertEquals(Path.of("src/b.png"), parsed.get(1).source());
    assertEquals(Path.of("dst/b.png"), parsed.get(1).target());
  }

  @Test
  void readPairsFileRejectsMalformedLines(@TempDir Path tempDir) throws IOException {
    Path missingTab = tempDir.resolve("missing_tab.txt");
    Files.writeString(missingTab, "src/a.png dst/a.dds\n", StandardCharsets.UTF_8);
    assertThrows(IllegalArgumentException.class, () -> Convert.readPairsFile(missingTab));

    Path emptyTarget = tempDir.resolve("empty_target.txt");
    Files.writeString(emptyTarget, "src/a.png\t\n", StandardCharsets.UTF_8);
    assertThrows(IllegalArgumentException.class, () -> Convert.readPairsFile(emptyTarget));
  }

  @Test
  void runFilesModeConvertsSpecifiedPairsOnly(@TempDir Path tempDir) throws IOException {
    Path srcA = writeTestPng(tempDir.resolve("a.png"), 0xFF0000);
    Path srcB = writeTestPng(tempDir.resolve("b.png"), 0x00FF00);
    Path outA = tempDir.resolve("out/a.png");
    Path outB = tempDir.resolve("out/b.png");
    Path pairs = tempDir.resolve("pairs.txt");
    Files.writeString(pairs, srcA + "\t" + outA + "\n" + srcB + "\t" + outB + "\n", StandardCharsets.UTF_8);

    Convert.run(new String[] {"--files", pairs.toString(), "-color", "-flip", "-format", "png"});

    assertTrue(Files.isRegularFile(outA));
    assertTrue(Files.isRegularFile(outB));
    BufferedImage imgA = ImageIO.read(outA.toFile());
    BufferedImage imgB = ImageIO.read(outB.toFile());
    assertEquals(0xFF0000, imgA.getRGB(0, 0) & 0xFFFFFF);
    assertEquals(0x00FF00, imgB.getRGB(0, 0) & 0xFFFFFF);
  }

  private static Path writeTestPng(Path path, int rgb) throws IOException {
    BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < 4; y++) {
      for (int x = 0; x < 4; x++) {
        img.setRGB(x, y, rgb);
      }
    }
    ImageIO.write(img, "PNG", path.toFile());
    return path;
  }
}
