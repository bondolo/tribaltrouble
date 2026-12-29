package com.oddlabs.imageutil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.procedural.Channel;
import com.oddlabs.procedural.Layer;
import com.oddlabs.util.DXTImage;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link TextureProcessor} usage-mode inference, basisu command construction, and normal-map encoding.
@NullMarked
final class TextureProcessorTest {

  @Test
  void determineModeInfersNormalMapAndPreservesPrecedence() {
    assertEquals(
        TextureProcessor.UsageMode.NORMAL_MAP,
        TextureProcessor.determineMode(Path.of("trees_normal.png"), List.of("-color", "-mipmaps")));
    assertEquals(
        TextureProcessor.UsageMode.NORMAL_MAP,
        TextureProcessor.determineMode(Path.of("trees_normal.png"), List.of("-data", "-mipmaps")));
    assertEquals(
        TextureProcessor.UsageMode.NORMAL_MAP,
        TextureProcessor.determineMode(Path.of("bark_bump.png"), List.of("-color")));
    assertEquals(
        TextureProcessor.UsageMode.NORMAL_MAP,
        TextureProcessor.determineMode(Path.of("custom.png"), List.of("-normal")));
    assertEquals(
        TextureProcessor.UsageMode.NORMAL_MAP,
        TextureProcessor.determineMode(Path.of("custom.png"), List.of("-usage", "normal")));
    assertEquals(
        TextureProcessor.UsageMode.DATA_LINEAR,
        TextureProcessor.determineMode(Path.of("rock_mica.png"), List.of("-color")));
    assertEquals(
        TextureProcessor.UsageMode.DATA_LINEAR,
        TextureProcessor.determineMode(Path.of("viking_peon_team.png"), List.of("-color")));
    assertEquals(
        TextureProcessor.UsageMode.DATA_LINEAR, TextureProcessor.determineMode(Path.of("mask.png"), List.of("-data")));
    assertEquals(
        TextureProcessor.UsageMode.COLOR_SRGB, TextureProcessor.determineMode(Path.of("trees.png"), List.of("-color")));
  }

  @Test
  void buildBasisuDdsCommandUsesLinearAndMipRenormForNormalMaps() {
    List<String> cmd =
        TextureProcessor.buildBasisuDdsCommand(
            "basisu",
            Path.of("input.png"),
            Path.of("output.dds"),
            List.of("-color", "-flip", "-mipmaps", "-format", "dds"),
            TextureProcessor.UsageMode.NORMAL_MAP,
            "BC3");

    assertTrue(cmd.contains("-dds"));
    assertTrue(cmd.contains("-dds_format"));
    assertTrue(cmd.contains("BC3"));
    assertTrue(cmd.contains("-linear"));
    assertTrue(cmd.contains("-mipmap"));
    assertTrue(cmd.contains("-mip_linear"));
    assertTrue(cmd.contains("-mip_renorm"));
    assertTrue(cmd.contains("-y_flip"));
    assertFalse(cmd.contains("-ktx2"));
    assertFalse(cmd.contains("-mip_srgb"));
  }

  @Test
  void buildBasisuDdsCommandOmitsMipRenormWhenMipmapsDisabled() {
    List<String> cmd =
        TextureProcessor.buildBasisuDdsCommand(
            "basisu",
            Path.of("input.png"),
            Path.of("output.dds"),
            List.of("-normal", "-flip"),
            TextureProcessor.UsageMode.NORMAL_MAP,
            "BC1");

    assertTrue(cmd.contains("-dds"));
    assertTrue(cmd.contains("BC1"));
    assertTrue(cmd.contains("-linear"));
    assertFalse(cmd.contains("-mipmap"));
    assertFalse(cmd.contains("-mip_renorm"));
  }

  @Test
  void buildBasisuDdsCommandKeepsLinearDataWithoutMipRenorm() {
    List<String> cmd =
        TextureProcessor.buildBasisuDdsCommand(
            "basisu",
            Path.of("input.png"),
            Path.of("output.dds"),
            List.of("-data", "-mipmaps"),
            TextureProcessor.UsageMode.DATA_LINEAR,
            "BC1");

    assertTrue(cmd.contains("-dds"));
    assertTrue(cmd.contains("-linear"));
    assertTrue(cmd.contains("-mip_linear"));
    assertFalse(cmd.contains("-mip_renorm"));
    assertFalse(cmd.contains("-mip_srgb"));
  }

  @Test
  void buildBasisuDdsCommandKeepsColorSrgbDirectWithoutLinearFlags() {
    List<String> cmd =
        TextureProcessor.buildBasisuDdsCommand(
            "basisu",
            Path.of("input.png"),
            Path.of("output.dds"),
            List.of("-color", "-mipmaps"),
            TextureProcessor.UsageMode.COLOR_SRGB,
            "BC1");

    assertTrue(cmd.contains("-dds"));
    assertTrue(cmd.contains("-mip_srgb"));
    assertFalse(cmd.contains("-linear"));
    assertFalse(cmd.contains("-mip_linear"));
    assertFalse(cmd.contains("-mip_renorm"));
  }

  @Test
  void buildBasisuDdsCommandRejectsMissingArgAndStbOnlyFlags() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            TextureProcessor.buildBasisuDdsCommand(
                "basisu",
                Path.of("input.png"),
                Path.of("output.dds"),
                List.of("-format"),
                TextureProcessor.UsageMode.COLOR_SRGB,
                "BC1"));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            TextureProcessor.buildBasisuDdsCommand(
                "basisu",
                Path.of("input.png"),
                Path.of("output.dds"),
                List.of("-usage"),
                TextureProcessor.UsageMode.COLOR_SRGB,
                "BC1"));
    for (String stbFlag : List.of("-gamma", "-half", "-bgra", "-argb")) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              TextureProcessor.buildBasisuDdsCommand(
                  "basisu",
                  Path.of("input.png"),
                  Path.of("output.dds"),
                  List.of(stbFlag),
                  TextureProcessor.UsageMode.COLOR_SRGB,
                  "BC1"));
    }
  }

  @Test
  void loadFileReadsGrayscaleWithoutGammaLift(@TempDir Path tempDir) throws IOException {
    BufferedImage byteGray = new BufferedImage(4, 4, BufferedImage.TYPE_BYTE_GRAY);
    for (int y = 0; y < 4; y++) {
      for (int x = 0; x < 4; x++) {
        byteGray.getRaster().setSample(x, y, 0, 128);
      }
    }
    Path byteGrayPath = tempDir.resolve("byte_gray.png");
    ImageIO.write(byteGray, "PNG", byteGrayPath.toFile());
    Layer byteLayer = TextureProcessor.loadFile(byteGrayPath);
    assertEquals(128.0f / 255.0f, byteLayer.r.getPixel(1, 1), 1e-3f);
    assertEquals(128.0f / 255.0f, byteLayer.g.getPixel(1, 1), 1e-3f);
    assertEquals(128.0f / 255.0f, byteLayer.b.getPixel(1, 1), 1e-3f);

    BufferedImage ushortGray = new BufferedImage(4, 4, BufferedImage.TYPE_USHORT_GRAY);
    for (int y = 0; y < 4; y++) {
      for (int x = 0; x < 4; x++) {
        ushortGray.getRaster().setSample(x, y, 0, 32768);
      }
    }
    Path ushortGrayPath = tempDir.resolve("ushort_gray.png");
    ImageIO.write(ushortGray, "PNG", ushortGrayPath.toFile());
    Layer ushortLayer = TextureProcessor.loadFile(ushortGrayPath);
    assertEquals(32768.0f / 65535.0f, ushortLayer.r.getPixel(1, 1), 1e-2f);
  }

  @Test
  void processFilesForceOverwritesNewerTarget(@TempDir Path tempDir) throws IOException {
    Path input = writeSyntheticNormalMap(tempDir.resolve("src_normal.png"), 16, 16, false);
    Path output = tempDir.resolve("src_normal.dds");
    Files.writeString(output, "stale");
    Files.setLastModifiedTime(input, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));
    Files.setLastModifiedTime(output, FileTime.from(Instant.parse("2030-01-01T00:00:00Z")));

    TextureProcessor.processFiles(
        Stream.of(new TextureProcessor.SourceTarget(input, output)), List.of("-normal", "-stb", "-force"));

    DXTImage dds = DXTImage.read(output);
    assertEquals(16, dds.getWidth());
    assertEquals(16, dds.getHeight());
  }

  @Test
  void processFileWithHalfRoutesToStbEvenWhenBasisuConfigured(@TempDir Path tempDir) throws IOException {
    Path input = writeSyntheticNormalMap(tempDir.resolve("decal.png"), 32, 32, true);
    Path output = tempDir.resolve("decal.dds");

    String previous = System.getProperty("basisu.path");
    System.setProperty("basisu.path", "/nonexistent/basisu");
    try {
      TextureProcessor.processFile(input, List.of("-color", "-half", "-flip", "-mipmaps"), output);
    } finally {
      if (previous != null) {
        System.setProperty("basisu.path", previous);
      } else {
        System.clearProperty("basisu.path");
      }
    }

    DXTImage dds = DXTImage.read(output);
    assertEquals(16, dds.getWidth());
    assertEquals(16, dds.getHeight());
    assertEquals(5, dds.getNumMipMaps());
  }

  @Test
  void renormalizeNormalMapRestoresUnitLengthAndPreservesAlpha() {
    Channel r = new Channel(2, 1);
    Channel g = new Channel(2, 1);
    Channel b = new Channel(2, 1);
    Channel a = new Channel(2, 1);

    // Pixel 0: shrunk normal (0.3, 0.0, 0.4) -> encoded as (0.65, 0.5, 0.7), unit is (0.6, 0.0, 0.8)
    r.putPixel(0, 0, 0.65f);
    g.putPixel(0, 0, 0.5f);
    b.putPixel(0, 0, 0.7f);
    a.putPixel(0, 0, 0.25f);

    // Pixel 1: degenerate zero vector (0, 0, 0) -> encoded as (0.5, 0.5, 0.5), fallback to (0, 0, 1)
    r.putPixel(1, 0, 0.5f);
    g.putPixel(1, 0, 0.5f);
    b.putPixel(1, 0, 0.5f);
    a.putPixel(1, 0, 0.75f);

    Layer layer = new Layer(r, g, b, a);
    TextureProcessor.renormalizeNormalMap(layer);

    assertEquals(0.8f, layer.r.getPixel(0, 0), 1e-5f);
    assertEquals(0.5f, layer.g.getPixel(0, 0), 1e-5f);
    assertEquals(0.9f, layer.b.getPixel(0, 0), 1e-5f);
    assertEquals(0.25f, layer.a.getPixel(0, 0), 1e-5f);

    assertEquals(0.5f, layer.r.getPixel(1, 0), 1e-5f);
    assertEquals(0.5f, layer.g.getPixel(1, 0), 1e-5f);
    assertEquals(1.0f, layer.b.getPixel(1, 0), 1e-5f);
    assertEquals(0.75f, layer.a.getPixel(1, 0), 1e-5f);
  }

  @Test
  void processNormalMapWithStbFallbackProducesReadableDdsWithMipmaps(@TempDir Path tempDir) throws IOException {
    Path input = writeSyntheticNormalMap(tempDir.resolve("bark_normal.png"), 32, 32, true);
    Path output = tempDir.resolve("bark_normal.dds");

    TextureProcessor.processFile(input, List.of("-normal", "-flip", "-mipmaps", "-stb"), output);

    DXTImage dds = DXTImage.read(output);
    assertEquals(32, dds.getWidth());
    assertEquals(32, dds.getHeight());
    assertEquals(DXTImage.FOURCC_DXT5, dds.getFourCC());
    assertEquals(6, dds.getNumMipMaps());
  }

  @Test
  void processNormalMapWithBasisuProducesReadableDdsWithMipmaps(@TempDir Path tempDir) throws IOException {
    String basisu = findBasisuOnPath();
    Assumptions.assumeTrue(basisu != null, "basisu CLI not found on PATH");

    Path input = writeSyntheticNormalMap(tempDir.resolve("trees_normal.png"), 32, 32, true);
    Path output = tempDir.resolve("trees_normal.dds");

    String previous = System.getProperty("basisu.path");
    System.setProperty("basisu.path", basisu);
    try {
      TextureProcessor.processFile(input, List.of("-normal", "-flip", "-mipmaps"), output);
    } finally {
      if (previous != null) {
        System.setProperty("basisu.path", previous);
      } else {
        System.clearProperty("basisu.path");
      }
    }

    DXTImage dds = DXTImage.read(output);
    assertEquals(32, dds.getWidth());
    assertEquals(32, dds.getHeight());
    assertEquals(DXTImage.FOURCC_DXT5, dds.getFourCC());
    assertEquals(6, dds.getNumMipMaps());
  }

  private static Path writeSyntheticNormalMap(Path path, int width, int height, boolean withAlpha) throws IOException {
    BufferedImage image =
        new BufferedImage(width, height, withAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        double nx = Math.sin(x * 0.25) * 0.6;
        double ny = Math.cos(y * 0.25) * 0.6;
        double nz = Math.sqrt(Math.max(0.0, 1.0 - nx * nx - ny * ny));
        int r = Math.clamp(Math.round((nx * 0.5 + 0.5) * 255.0), 0, 255);
        int g = Math.clamp(Math.round((ny * 0.5 + 0.5) * 255.0), 0, 255);
        int b = Math.clamp(Math.round((nz * 0.5 + 0.5) * 255.0), 0, 255);
        int a = withAlpha ? Math.clamp((x * 255) / Math.max(1, width - 1), 0, 255) : 255;
        image.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
      }
    }
    ImageIO.write(image, "PNG", path.toFile());
    return path;
  }

  private static @Nullable String findBasisuOnPath() {
    String pathEnv = System.getenv("PATH");
    if (pathEnv == null) {
      return null;
    }
    String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "basisu.exe" : "basisu";
    for (String dir : pathEnv.split(File.pathSeparator)) {
      File candidate = new File(dir, exe);
      if (candidate.isFile() && candidate.canExecute()) {
        return candidate.getAbsolutePath();
      }
    }
    return null;
  }
}
