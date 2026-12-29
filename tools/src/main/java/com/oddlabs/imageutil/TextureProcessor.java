package com.oddlabs.imageutil;

import com.oddlabs.procedural.Channel;
import com.oddlabs.procedural.Layer;
import com.oddlabs.util.DXTImage;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.stream.ImageInputStream;
import org.jspecify.annotations.Nullable;
import org.lwjgl.stb.STBDXT;
import org.lwjgl.system.MemoryUtil;

/// Utility class for processing textures (loading, transforming, and saving as DDS).
public final class TextureProcessor {

  enum UsageMode {
    COLOR_SRGB,
    DATA_LINEAR,
    NORMAL_MAP
  }

  private static final float MIN_NORMAL_LEN_SQ = 1e-8f;
  private static final int BC1_BLOCK_BYTES = 8;
  private static final int BC3_BLOCK_BYTES = 16;
  private static final int DXT_RAW_BLOCK_BYTES = 64;
  private static final Set<String> STB_ONLY_OPERATIONS = Set.of("-stb", "-gamma", "-half", "-bgra", "-argb");

  public record SourceTarget(Path source, Path target) {}

  private TextureProcessor() {}

  /// Processes a single file to a specific output file.
  public static void processFile(Path infile, List<String> operations, Path outfile) throws IOException {
    String basisuPath = System.getProperty("basisu.path");
    UsageMode usageMode = determineMode(infile, operations);

    boolean useStb = operations.stream().anyMatch(STB_ONLY_OPERATIONS::contains);

    if (basisuPath != null && outfile.toString().endsWith(".dds") && !useStb) {
      // High quality path using basisu CLI
      processWithBasisu(infile, operations, outfile, basisuPath, usageMode);
    } else {
      // Standard fallback path using STB (High quality DXT5/1)
      Layer[] images = new Layer[] {loadFile(infile)};
      images = applyOperations(operations.iterator(), images, infile);

      Files.createDirectories(outfile.getParent());
      save(outfile, images);
    }
  }

  private static void processWithBasisu(
      Path infile, List<String> operations, Path outfile, String basisuPath, UsageMode usageMode) throws IOException {
    Path workDir = Files.createTempDirectory("basisu_work");
    try {
      // copy input to workDir to have a clean, known name
      Path inputCopy = workDir.resolve("input.png");
      Files.copy(infile, inputCopy);

      // Direct DDS encoding avoids ETC1S codebook smearing on diffuse textures and preserves linear normal/data maps.
      String ddsFormat = hasAlphaChannel(infile) ? "BC3" : "BC1";
      Path outDds = workDir.resolve("output.dds");
      List<String> ddsCmd = buildBasisuDdsCommand(basisuPath, inputCopy, outDds, operations, usageMode, ddsFormat);
      execute(ddsCmd, workDir);
      if (!Files.exists(outDds)) {
        throw new IOException("Basisu failed to create " + ddsFormat + " DDS output in " + workDir);
      }
      Files.createDirectories(outfile.getParent());
      Files.move(outDds, outfile, StandardCopyOption.REPLACE_EXISTING);

    } finally {
      deleteDirectory(workDir);
    }
  }

  static List<String> buildBasisuDdsCommand(
      String basisuPath, Path inputCopy, Path outDds, List<String> operations, UsageMode usageMode, String ddsFormat) {
    boolean mipmaps = false;
    boolean flip = false;
    for (int i = 0; i < operations.size(); i++) {
      String op = operations.get(i);
      switch (op) {
        case "-mipmaps" -> mipmaps = true;
        case "-flip" -> flip = true;
        case "-format", "-usage" -> {
          if (i + 1 >= operations.size()) {
            throw new IllegalArgumentException("Missing value after " + op);
          }
          i++;
        }
        case "-gamma", "-half", "-bgra", "-argb" ->
            throw new IllegalArgumentException(
                "Operation "
                    + op
                    + " is not supported on the basisu direct DDS path; pass -stb to use the STB pipeline");
        case "-color", "-data", "-normal", "-force", "-stb" -> {}
        default -> {}
      }
    }

    boolean isNormalMap = usageMode == UsageMode.NORMAL_MAP;
    boolean isLinear = usageMode != UsageMode.COLOR_SRGB;

    List<String> cmd = new ArrayList<>();
    cmd.add(basisuPath);
    cmd.add("-dds");
    cmd.add("-dds_format");
    cmd.add(ddsFormat);
    cmd.add("-file");
    cmd.add(inputCopy.toAbsolutePath().toString());
    cmd.add("-output_file");
    cmd.add(outDds.toAbsolutePath().toString());
    if (isLinear) {
      cmd.add("-linear");
    }
    if (mipmaps) {
      cmd.add("-mipmap");
      cmd.add(isLinear ? "-mip_linear" : "-mip_srgb");
      if (isNormalMap) {
        cmd.add("-mip_renorm");
      }
    }
    if (flip) {
      cmd.add("-y_flip");
    }
    return cmd;
  }

  private static void deleteDirectory(Path path) throws IOException {
    if (Files.exists(path)) {
      try (Stream<Path> s = Files.walk(path)) {
        s.sorted(Comparator.reverseOrder())
            .forEach(p -> {
              try {
                Files.delete(p);
              } catch (IOException e) {
                // ignore
              }
            });
      }
    }
  }

  private static void execute(List<String> command, Path workingDir) throws IOException {
    try (Process process =
        new ProcessBuilder(command)
            .directory(workingDir.toFile())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()) {
      int exitCode = process.waitFor();
      if (exitCode != 0) {
        System.err.println("Basisu command failed in " + workingDir + ": " + String.join(" ", command));
        process.getErrorStream().transferTo(System.err);
        throw new IOException("basisu failed with exit code " + exitCode);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("basisu execution interrupted", e);
    }
  }

  /// Processes all PNG files in a directory into an output directory.
  public static void processBatch(Path inputDir, List<String> operations, Path outputDir) throws IOException {
    Files.createDirectories(outputDir);
    try (Stream<Path> stream = Files.list(inputDir)) {
      processFiles(stream, operations, outputDir);
    }
  }

  public static void processFiles(Stream<Path> stream, List<String> operations, Path outputDir) throws IOException {
    String format = "dds";
    // Check for -format in operations
    for (int i = 0; i < operations.size(); i++) {
      if ("-format".equals(operations.get(i)) && i + 1 < operations.size()) {
        format = operations.get(i + 1);
        break;
      }
    }

    var finalFormat = format;
    try {
      processFiles(
          stream
              .filter(Files::isRegularFile)
              .filter(sourceFile -> sourceFile.toString().endsWith(".png"))
              .map(sourceFile -> {
                var filename = sourceFile.getFileName().toString();
                String baseName = filename.substring(0, filename.lastIndexOf('.'));
                return new SourceTarget(sourceFile, outputDir.resolve(baseName + "." + finalFormat));
              }),
          operations);
    } catch (UncheckedIOException uioe) {
      throw uioe.getCause();
    }
  }

  public static void processFiles(Stream<SourceTarget> stream, List<String> operations) throws IOException {
    boolean force = operations.contains("-force");
    try {
      stream
          .filter(st -> {
            if (force) {
              return true;
            }
            try {
              // check if target is absent or if the source file is newer than the target
              return !Files.exists(st.target)
                  || Files.getLastModifiedTime(st.source).compareTo(Files.getLastModifiedTime(st.target)) >= 0;
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          })
          .parallel()
          .forEach(st -> {
            try {
              IO.println("Batch processing: " + st.source.getFileName() + " -> " + st.target.getFileName());
              processFile(st.source, operations, st.target);
            } catch (IOException e) {
              throw new UncheckedIOException("Failed to process " + st.source, e);
            }
          });
    } catch (UncheckedIOException uioe) {
      throw uioe.getCause();
    }
  }

  private static Layer[] applyOperations(Iterator<String> args, Layer[] images, Path infile) {
    UsageMode inferred = inferUsageFromName(infile);
    UsageMode usageMode = inferred;
    while (args.hasNext()) {
      String op = args.next();
      if ("-usage".equals(op) && args.hasNext()) {
        String value = args.next().toLowerCase(Locale.ROOT);
        if ("normal".equals(value) || "bump".equals(value)) {
          usageMode = UsageMode.NORMAL_MAP;
        } else if ("data".equals(value) || "linear".equals(value)) {
          if (inferred != UsageMode.NORMAL_MAP) {
            usageMode = UsageMode.DATA_LINEAR;
          }
        } else if ("color".equals(value) || "srgb".equals(value)) {
          if (inferred == UsageMode.COLOR_SRGB) {
            usageMode = UsageMode.COLOR_SRGB;
          }
        }
        continue;
      }
      if ("-normal".equals(op)) {
        usageMode = UsageMode.NORMAL_MAP;
        continue;
      }
      if ("-data".equals(op)) {
        if (inferred != UsageMode.NORMAL_MAP) {
          usageMode = UsageMode.DATA_LINEAR;
        }
        continue;
      }
      if ("-color".equals(op)) {
        if (inferred == UsageMode.COLOR_SRGB) {
          usageMode = UsageMode.COLOR_SRGB;
        }
        continue;
      }
      images = applyOperation(op, args, images, usageMode);
    }
    return images;
  }

  private static Layer[] applyOperation(String op, Iterator<String> args, Layer[] images, UsageMode usageMode) {
    switch (op) {
      case "-mipmaps" -> {
        if (images.length != 1)
          throw new IllegalArgumentException("Can only create mipmaps from one image, not " + images.length);
        List<Layer> mipmaps = new ArrayList<>();
        Layer current = images[0];
        mipmaps.add(current);
        while (current.getWidth() > 1 || current.getHeight() > 1) {
          current = current.copy();
          switch (usageMode) {
            case COLOR_SRGB -> current.scaleHalfLinear();
            case DATA_LINEAR -> current.scaleHalf();
            case NORMAL_MAP -> {
              current.scaleHalf();
              renormalizeNormalMap(current);
            }
          }
          mipmaps.add(current);
        }
        images = mipmaps.toArray(new Layer[0]);
      }
      case "-half" -> {
        for (Layer image : images) {
          image.scaleHalf();
        }
      }
      case "-format" -> args.next(); // Skip, used for extension determination only
      case "-flip" -> {
        for (Layer image : images) {
          image.flipV();
        }
      }
      case "-uastc" -> {
        // Basis-specific, ignored in fallback path
      }
      case "-force" -> {
        // Handled in processFiles
      }
      case "-stb" -> {
        // Forcing STB path, handled in processFile
      }
      case "-gamma" -> {
        String gamma_str = args.next();
        float gamma = Float.parseFloat(gamma_str);
        for (Layer image : images) {
          image.gamma(gamma);
        }
      }
      case "-bgra" -> {
        for (Layer image : images) {
          Channel temp = image.r;
          image.r = image.b;
          image.b = temp;
        }
      }
      case "-argb" -> {
        for (Layer image : images) {
          Channel old_r = image.r;
          Channel old_g = image.g;
          Channel old_b = image.b;
          Channel old_a = image.a;
          if (old_a == null) {
            old_a = new Channel(image.getWidth(), image.getHeight());
            old_a.fill(1.0f);
          }
          image.r = old_a;
          image.g = old_r;
          image.b = old_g;
          image.a = old_b;
        }
      }
      default -> throw new IllegalArgumentException("Unknown operation: " + op);
    }
    return images;
  }

  static void renormalizeNormalMap(Layer layer) {
    int width = layer.getWidth();
    int height = layer.getHeight();
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        float nx = layer.r.getPixel(x, y) * 2.0f - 1.0f;
        float ny = layer.g.getPixel(x, y) * 2.0f - 1.0f;
        float nz = layer.b.getPixel(x, y) * 2.0f - 1.0f;
        float lenSq = nx * nx + ny * ny + nz * nz;
        if (lenSq > MIN_NORMAL_LEN_SQ) {
          float invLen = 1.0f / (float) Math.sqrt(lenSq);
          nx *= invLen;
          ny *= invLen;
          nz *= invLen;
        } else {
          nx = 0.0f;
          ny = 0.0f;
          nz = 1.0f;
        }
        layer.r.putPixel(x, y, nx * 0.5f + 0.5f);
        layer.g.putPixel(x, y, ny * 0.5f + 0.5f);
        layer.b.putPixel(x, y, nz * 0.5f + 0.5f);
      }
    }
  }

  static UsageMode determineMode(Path infile, List<String> operations) {
    UsageMode inferred = inferUsageFromName(infile);
    if (inferred == UsageMode.NORMAL_MAP) {
      return UsageMode.NORMAL_MAP;
    }
    UsageMode explicit = parseExplicitMode(operations);
    if (explicit == UsageMode.NORMAL_MAP) {
      return UsageMode.NORMAL_MAP;
    }
    if (inferred == UsageMode.DATA_LINEAR) {
      return UsageMode.DATA_LINEAR;
    }
    return explicit != null ? explicit : UsageMode.COLOR_SRGB;
  }

  private static @Nullable UsageMode parseExplicitMode(List<String> operations) {
    for (int i = 0; i < operations.size(); i++) {
      String op = operations.get(i);
      if ("-normal".equals(op)) {
        return UsageMode.NORMAL_MAP;
      }
      if ("-data".equals(op)) {
        return UsageMode.DATA_LINEAR;
      }
      if ("-color".equals(op)) {
        return UsageMode.COLOR_SRGB;
      }
      if ("-usage".equals(op) && i + 1 < operations.size()) {
        String value = operations.get(i + 1).toLowerCase(Locale.ROOT);
        if ("normal".equals(value) || "bump".equals(value)) {
          return UsageMode.NORMAL_MAP;
        }
        if ("data".equals(value) || "linear".equals(value)) {
          return UsageMode.DATA_LINEAR;
        }
        if ("color".equals(value) || "srgb".equals(value)) {
          return UsageMode.COLOR_SRGB;
        }
      }
    }
    return null;
  }

  private static UsageMode inferUsageFromName(Path infile) {
    String lowerName = infile.getFileName().toString().toLowerCase(Locale.ROOT);
    int dot = lowerName.lastIndexOf('.');
    String lowerStem = dot >= 0 ? lowerName.substring(0, dot) : lowerName;
    if (lowerName.contains("normal") || lowerName.contains("bump")) {
      return UsageMode.NORMAL_MAP;
    }
    if (lowerStem.endsWith("_team") || lowerName.contains("mica") || lowerName.contains("data")) {
      return UsageMode.DATA_LINEAR;
    }
    return UsageMode.COLOR_SRGB;
  }

  private static boolean hasAlphaChannel(Path file) throws IOException {
    try (ImageInputStream stream = ImageIO.createImageInputStream(file.toFile())) {
      if (stream != null) {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
        if (readers.hasNext()) {
          ImageReader reader = readers.next();
          try {
            reader.setInput(stream);
            ImageTypeSpecifier rawType = reader.getRawImageType(0);
            if (rawType != null) {
              return rawType.getColorModel().hasAlpha();
            }
          } finally {
            reader.dispose();
          }
        }
      }
    }
    try (var in = new BufferedInputStream(Files.newInputStream(file))) {
      BufferedImage image = ImageIO.read(in);
      if (image == null) {
        throw new IOException("Failed to decode image for alpha check: " + file);
      }
      return image.getColorModel().hasAlpha();
    }
  }

  public static Layer loadFile(Path file) throws IOException {
    try (var in = new BufferedInputStream(Files.newInputStream(file))) {
      BufferedImage image = ImageIO.read(in);
      int width = image.getWidth();
      int height = image.getHeight();
      boolean hasAlpha = image.getColorModel().hasAlpha();
      byte[] bytes;
      if (GrayscaleSamples.isRawGrayscale(image)) {
        bytes = GrayscaleSamples.readRawGrayscaleRgbaBytes(image);
      } else {
        bytes = new byte[width * height * 4];
        int index = 0;
        int[] ints = new int[width * height];
        image.getRGB(0, 0, width, height, ints, 0, width);
        for (int argb : ints) {
          byte a = (byte) ((argb >> 24) & 0xff);
          byte r = (byte) ((argb >> 16) & 0xff);
          byte g = (byte) ((argb >> 8) & 0xff);
          byte b = (byte) ((argb) & 0xff);
          bytes[index++] = r;
          bytes[index++] = g;
          bytes[index++] = b;
          bytes[index++] = a;
        }
      }
      Layer layer = new Layer(width, height);
      if (hasAlpha) {
        layer.a = new Channel(width, height);
      }
      layer.loadFromBytes(bytes);
      return layer;
    }
  }

  public static void saveDDS(Path file, Layer[] images) throws IOException {
    int width = images[0].getWidth();
    int height = images[0].getHeight();
    boolean hasAlpha = images[0].a != null;
    int fourCC = hasAlpha ? DXTImage.FOURCC_DXT5 : DXTImage.FOURCC_DXT1;

    byte[][] mipmap_bytes = new byte[images.length][];
    ByteBuffer blockBuffer = MemoryUtil.memAlloc(DXT_RAW_BLOCK_BYTES);

    try {
      for (int i = 0; i < images.length; i++) {
        Layer layer = images[i];
        int w = layer.getWidth();
        int h = layer.getHeight();
        byte[] rgba = layer.convertToBytes();

        int blockSize = hasAlpha ? BC3_BLOCK_BYTES : BC1_BLOCK_BYTES;
        int numBlocksX = (w + 3) / 4;
        int numBlocksY = (h + 3) / 4;
        int compressedSize = numBlocksX * numBlocksY * blockSize;

        ByteBuffer compressedBuffer = MemoryUtil.memAlloc(compressedSize);

        try {
          for (int by = 0; by < numBlocksY; by++) {
            for (int bx = 0; bx < numBlocksX; bx++) {
              blockBuffer.clear();
              for (int py = 0; py < 4; py++) {
                int sy = Math.min(by * 4 + py, h - 1);
                for (int px = 0; px < 4; px++) {
                  int sx = Math.min(bx * 4 + px, w - 1);
                  int srcIdx = (sy * w + sx) * 4;
                  blockBuffer.put(rgba[srcIdx]);
                  blockBuffer.put(rgba[srcIdx + 1]);
                  blockBuffer.put(rgba[srcIdx + 2]);
                  blockBuffer.put(rgba[srcIdx + 3]);
                }
              }
              blockBuffer.flip();

              long compressedBlockAddr =
                  MemoryUtil.memAddress(compressedBuffer) + (long) (by * numBlocksX + bx) * blockSize;
              STBDXT.nstb_compress_dxt_block(
                  compressedBlockAddr, MemoryUtil.memAddress(blockBuffer), hasAlpha ? 1 : 0, STBDXT.STB_DXT_HIGHQUAL);
            }
          }
          byte[] compressedData = new byte[compressedSize];
          compressedBuffer.get(compressedData);
          mipmap_bytes[i] = compressedData;
        } finally {
          MemoryUtil.memFree(compressedBuffer);
        }
      }
    } finally {
      MemoryUtil.memFree(blockBuffer);
    }

    new DXTImage((short) width, (short) height, fourCC, mipmap_bytes).write(file);
  }

  private static void save(Path file, Layer[] images) throws IOException {
    String filename = file.getFileName().toString();
    String extension = filename.substring(filename.lastIndexOf('.') + 1);
    switch (extension) {
      case "dds" -> saveDDS(file, images);
      case "png" -> {
        if (images.length != 1) throw new IllegalArgumentException("Can't save more than 1 image in .png format");
        images[0].saveAsPNG(file);
      }
      default -> throw new IllegalArgumentException("Unknown image extension: " + extension);
    }
  }
}
