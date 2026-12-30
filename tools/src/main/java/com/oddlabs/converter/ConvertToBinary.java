package com.oddlabs.converter;

import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// CLI tool compiling glTF 2.0 (`.gltf` + `.bin` or `.glb`) assets incrementally into lean runtime `.glb` files and
/// emitting `geometry-bounds.json` (`version: 2`).
public final class ConvertToBinary {
  private static final String GLB_SUFFIX = ".glb";
  private static final String GLTF_SUFFIX = ".gltf";
  private static final String STAMP_TOOL_PREFIX = "tool=";
  private static final String STAMP_GLTF_KIND = "gltf";
  private static final Pattern LOGICAL_ID_PATTERN = Pattern.compile("^[a-z0-9_]+(/[a-z0-9_]+)+$");

  /// Summary counts of compiled, cache-reused, and pruned runtime `.glb` outputs from an incremental run.
  public record Stats(int compiledGltf, int cachedGltf, int deletedOutputs) {}

  private record CachedSprite(String sha256, GeometryBoundsManifest.ModelBoundsEntry bounds) {}

  private record GeometryStamp(String toolFingerprint, Map<String, CachedSprite> gltfSprites) {}

  void main(String... args) {
    try {
      if (args.length > 0 && args[0].startsWith("--")) {
        runFlagCli(args);
        return;
      }
      if (args.length != 3) {
        throw new IllegalArgumentException(
            "Invalid arguments: expected (--models-dir <dir> --out <dir> --bounds <file> [--stamp <file> --tool-hash"
                + " <hash>]) or (<models_dir> <build_dir> <bounds_json_file>)");
      }
      convert(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
    } catch (Exception e) {
      System.err.println("Error converting geometry assets: " + e.getMessage());
      e.printStackTrace(System.err);
      System.exit(1);
    }
  }

  private static void runFlagCli(String[] args) throws IOException {
    Path modelsDir = null;
    Path buildDir = null;
    Path boundsFile = null;
    Path stampFile = null;
    String toolHash = null;

    for (int i = 0; i < args.length; i++) {
      String flag = args[i];
      if (i + 1 >= args.length) {
        throw new IllegalArgumentException("Missing value for flag " + flag);
      }
      String val = args[++i];
      switch (flag) {
        case "--models-dir" -> modelsDir = Path.of(val);
        case "--out" -> buildDir = Path.of(val);
        case "--bounds" -> boundsFile = Path.of(val);
        case "--stamp" -> stampFile = Path.of(val);
        case "--tool-hash" -> toolHash = val;
        default -> throw new IllegalArgumentException("Unknown flag: " + flag);
      }
    }
    if (modelsDir == null || buildDir == null || boundsFile == null) {
      throw new IllegalArgumentException("--models-dir, --out, and --bounds are required");
    }
    convertIncremental(modelsDir, buildDir, boundsFile, stampFile, toolHash);
  }

  /// Compiles all glTF 2.0 assets in `modelsDir` to runtime `.glb` files under `buildDir` and writes
  /// `geometry-bounds.json` to `boundsJsonFile`.
  public static void convert(Path modelsDir, Path buildDir, Path boundsJsonFile) throws IOException {
    convertIncremental(modelsDir, buildDir, boundsJsonFile, null, null);
  }

  /// Incrementally compiles glTF 2.0 assets using content-SHA-256 stamp entries when `stampFile` and `toolFingerprint`
  /// are provided, pruning stale output files from `buildDir`.
  public static Stats convertIncremental(
      Path modelsDir, Path buildDir, Path boundsJsonFile, @Nullable Path stampFile, @Nullable String toolFingerprint)
      throws IOException {
    if (!Files.isDirectory(modelsDir)) {
      throw new IOException("Models directory does not exist: " + modelsDir);
    }
    Files.createDirectories(buildDir);
    String effectiveTool = toolFingerprint != null ? toolFingerprint : "";
    GeometryStamp previous =
        (stampFile != null && !effectiveTool.isEmpty())
            ? readGeometryStamp(stampFile)
            : new GeometryStamp("", Map.of());
    boolean sameTool = !effectiveTool.isEmpty() && effectiveTool.equals(previous.toolFingerprint());

    Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels = new TreeMap<>();
    Map<String, CachedSprite> nextGltfStamp = new TreeMap<>();
    Set<Path> expectedOutputs = new HashSet<>();

    List<Path> sourceFiles;
    try (Stream<Path> walk = Files.walk(modelsDir)) {
      sourceFiles =
          walk.filter(Files::isRegularFile)
              .filter(ConvertToBinary::isGltfSource)
              .sorted(Comparator.comparing(p -> toUnixPath(modelsDir.relativize(p))))
              .toList();
    }

    int compiledGltf = 0;
    int cachedGltf = 0;
    Path normalizedBuild = buildDir.toAbsolutePath().normalize();
    Set<String> seenIds = new HashSet<>();
    Map<String, CachedSprite> prevEntries = sameTool ? previous.gltfSprites() : Map.of();

    for (Path sourceFile : sourceFiles) {
      String relPath = toUnixPath(modelsDir.relativize(sourceFile));
      String logicalId = stripGltfSuffix(relPath);
      if (!LOGICAL_ID_PATTERN.matcher(logicalId).matches()) {
        throw new IllegalArgumentException(
            "Invalid glTF logical model ID '" + logicalId + "' derived from " + sourceFile);
      }
      if (!seenIds.add(logicalId)) {
        throw new IllegalArgumentException(
            "Ambiguous duplicate glTF sources (.gltf and .glb) for logical ID '" + logicalId + "'");
      }

      Path targetGlb = normalizedBuild.resolve(logicalId + GLB_SUFFIX).normalize();
      expectedOutputs.add(targetGlb);

      GltfLoader.GltfSource source = GltfLoader.readSource(sourceFile);
      String inputHash = computeGltfInputHash(logicalId, source);
      CachedSprite cached = prevEntries.get(logicalId);
      GeometryBoundsManifest.ModelBoundsEntry glbBounds;
      if (cached != null && inputHash.equals(cached.sha256()) && Files.isRegularFile(targetGlb)) {
        glbBounds = cached.bounds();
        cachedGltf++;
      } else {
        GltfLoader.CompiledGltf compiled = GltfLoader.compileRuntime(source);
        glbBounds = compiled.asset().computeModelBoundsEntry();
        Path targetParent = targetGlb.getParent();
        if (targetParent != null) {
          Files.createDirectories(targetParent);
        }
        Files.write(targetGlb, compiled.runtimeGlbBytes());
        compiledGltf++;
      }

      nextGltfStamp.put(logicalId, new CachedSprite(inputHash, glbBounds));
      manifestModels.put(logicalId, glbBounds);
    }

    if (manifestModels.isEmpty()) {
      throw new IOException("No glTF sprites discovered in " + modelsDir);
    }

    int deletedOutputs = (stampFile != null) ? pruneUnexpectedOutputs(buildDir, expectedOutputs) : 0;

    Path parent = boundsJsonFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, manifestModels);
    try (var out = new BufferedOutputStream(Files.newOutputStream(boundsJsonFile))) {
      GeometryBoundsCodec.write(out, manifest);
    }

    if (stampFile != null) {
      writeGeometryStamp(stampFile, new GeometryStamp(effectiveTool, nextGltfStamp));
    }

    return new Stats(compiledGltf, cachedGltf, deletedOutputs);
  }

  private static boolean isGltfSource(Path path) {
    String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
    return lower.endsWith(GLB_SUFFIX) || lower.endsWith(GLTF_SUFFIX);
  }

  private static String stripGltfSuffix(String relUnixPath) {
    String lower = relUnixPath.toLowerCase(Locale.ROOT);
    if (lower.endsWith(GLTF_SUFFIX)) {
      return relUnixPath.substring(0, relUnixPath.length() - GLTF_SUFFIX.length());
    }
    return relUnixPath.substring(0, relUnixPath.length() - GLB_SUFFIX.length());
  }

  private static String toUnixPath(Path path) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < path.getNameCount(); i++) {
      if (i > 0) {
        sb.append('/');
      }
      sb.append(path.getName(i));
    }
    return sb.toString();
  }

  private static MessageDigest newSha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static void hashString(MessageDigest digest, String value) {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
    digest.update((byte) ':');
    digest.update(bytes);
    digest.update((byte) 0);
  }

  private static void hashBytes(MessageDigest digest, byte[] bytes) {
    digest.update((byte) 1);
    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
    digest.update((byte) ':');
    digest.update(bytes);
    digest.update((byte) 0);
  }

  private static String computeGltfInputHash(String logicalId, GltfLoader.GltfSource source) {
    MessageDigest digest = newSha256();
    hashString(digest, logicalId);
    hashString(digest, source.sourcePath().getFileName().toString());
    hashBytes(digest, source.rawBytes());
    for (GltfLoader.ExternalBuffer extBuf : source.externalBuffers()) {
      hashString(digest, extBuf.path().getFileName().toString());
      hashBytes(digest, extBuf.bytes());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static GeometryStamp readGeometryStamp(Path stampFile) throws IOException {
    if (!Files.isRegularFile(stampFile)) {
      return new GeometryStamp("", Map.of());
    }
    List<String> lines = Files.readAllLines(stampFile, StandardCharsets.UTF_8);
    if (lines.isEmpty() || !lines.getFirst().startsWith(STAMP_TOOL_PREFIX)) {
      return new GeometryStamp("", Map.of());
    }
    String toolHash = lines.getFirst().substring(STAMP_TOOL_PREFIX.length()).trim();
    Map<String, CachedSprite> gltfMap = new TreeMap<>();
    for (int i = 1; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.isBlank()) {
        continue;
      }
      int t1 = line.indexOf('\t');
      int t2 = t1 > 0 ? line.indexOf('\t', t1 + 1) : -1;
      int t3 = t2 > 0 ? line.indexOf('\t', t2 + 1) : -1;
      if (t1 <= 0 || t2 <= t1 + 1 || t3 <= t2 + 1 || t3 + 1 >= line.length()) {
        return new GeometryStamp("", Map.of());
      }
      String kind = line.substring(0, t1);
      if (!STAMP_GLTF_KIND.equals(kind)) {
        return new GeometryStamp("", Map.of());
      }
      String id = line.substring(t1 + 1, t2);
      String sha = line.substring(t2 + 1, t3);
      String json = line.substring(t3 + 1);
      GeometryBoundsManifest.ModelBoundsEntry bounds;
      try {
        bounds = GeometryBoundsCodec.decodeModelEntry(json, stampFile.toString());
      } catch (IOException _) {
        return new GeometryStamp("", Map.of());
      }
      gltfMap.put(id, new CachedSprite(sha, bounds));
    }
    return new GeometryStamp(toolHash, gltfMap);
  }

  private static void writeGeometryStamp(Path stampFile, GeometryStamp stamp) throws IOException {
    Path parent = stampFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    StringBuilder sb = new StringBuilder();
    sb.append(STAMP_TOOL_PREFIX).append(stamp.toolFingerprint()).append('\n');
    for (Map.Entry<String, CachedSprite> e : stamp.gltfSprites().entrySet()) {
      sb.append(STAMP_GLTF_KIND)
          .append('\t')
          .append(e.getKey())
          .append('\t')
          .append(e.getValue().sha256())
          .append('\t')
          .append(GeometryBoundsCodec.encodeModelEntry(e.getValue().bounds()))
          .append('\n');
    }
    Files.writeString(stampFile, sb.toString(), StandardCharsets.UTF_8);
  }

  private static int pruneUnexpectedOutputs(Path buildDir, Set<Path> expectedOutputs) throws IOException {
    Path root = buildDir.toAbsolutePath().normalize();
    if (!Files.isDirectory(root)) {
      return 0;
    }
    int deleted = 0;
    List<Path> allEntries;
    try (Stream<Path> walk = Files.walk(root)) {
      allEntries = walk.sorted(Comparator.reverseOrder()).toList();
    }
    for (Path entry : allEntries) {
      Path norm = entry.toAbsolutePath().normalize();
      if (norm.equals(root)) {
        continue;
      }
      if (Files.isRegularFile(norm)) {
        if (!expectedOutputs.contains(norm)) {
          Files.delete(norm);
          deleted++;
        }
      } else if (Files.isDirectory(norm)) {
        try (Stream<Path> children = Files.list(norm)) {
          if (children.findAny().isEmpty()) {
            Files.delete(norm);
          }
        }
      }
    }
    return deleted;
  }
}
