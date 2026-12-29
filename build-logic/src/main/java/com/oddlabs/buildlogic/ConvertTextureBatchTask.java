package com.oddlabs.buildlogic;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileType;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import org.gradle.work.ChangeType;
import org.gradle.work.FileChange;
import org.gradle.work.Incremental;
import org.gradle.work.InputChanges;

/// Incrementally and cacheably converts a directory of top-level PNGs via `com.oddlabs.imageutil.Convert --files`.
@CacheableTask
public abstract class ConvertTextureBatchTask extends DefaultTask {
  private static final String CONVERTER_MAIN_CLASS = "com.oddlabs.imageutil.Convert";
  private static final String DEFAULT_TARGET_EXT = "dds";
  private static final String PAIRS_FILE_NAME = "convert-pairs.txt";
  private static final String STAMP_TOOL_PREFIX = "tool=";
  private static final String STAMP_FILE_PREFIX = "file=";

  record Pair(Path source, Path target) {}

  record BatchPlan(List<Pair> toConvert, List<Path> toDelete) {}

  record BatchStamp(String toolFingerprint, Map<String, String> fileHashes) {}

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @Incremental
  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getInputDir();

  @OutputDirectory
  public abstract DirectoryProperty getOutputDir();

  @OutputFile
  public abstract RegularFileProperty getStampFile();

  @Input
  public abstract ListProperty<String> getConvertArgs();

  @Input
  public abstract Property<Boolean> getUseBasisu();

  @Internal
  public abstract Property<String> getBasisuExecutable();

  @TaskAction
  public void convert(InputChanges inputChanges) throws IOException {
    Path inDir = getInputDir().get().getAsFile().toPath();
    Path outDir = getOutputDir().get().getAsFile().toPath();
    List<String> convertArgs = getConvertArgs().get();
    String targetExt = resolveTargetExtension(convertArgs);
    Files.createDirectories(outDir);

    String toolHash = computeToolFingerprint(getConverterClasspath().getFiles(), convertArgs, getUseBasisu().get());
    Path stampFile = getStampFile().get().getAsFile().toPath();
    BatchStamp previous = readStamp(stampFile);

    BatchPlan plan;
    Map<String, String> nextFileHashes = new TreeMap<>();
    if (inputChanges.isIncremental()) {
      List<Path> changedFiles = new ArrayList<>();
      List<Path> removedFiles = new ArrayList<>();
      for (FileChange change : inputChanges.getFileChanges(getInputDir())) {
        if (change.getFileType() == FileType.DIRECTORY) {
          continue;
        }
        Path file = change.getFile().toPath();
        if (change.getChangeType() == ChangeType.REMOVED) {
          removedFiles.add(file);
        } else {
          changedFiles.add(file);
        }
      }
      plan = planIncremental(inDir, outDir, targetExt, changedFiles, removedFiles);
      Set<Path> convertingSources = new LinkedHashSet<>();
      for (Pair pair : plan.toConvert()) {
        convertingSources.add(pair.source());
      }
      boolean sameTool = toolHash.equals(previous.toolFingerprint());
      for (Path source : listTopLevelPngs(inDir)) {
        String name = source.getFileName().toString();
        String cachedHash = sameTool ? previous.fileHashes().get(name) : null;
        if (convertingSources.contains(source) || cachedHash == null) {
          nextFileHashes.put(name, sha256File(source));
        } else {
          nextFileHashes.put(name, cachedHash);
        }
      }
    } else if (toolHash.equals(previous.toolFingerprint())) {
      plan = planMissingOrChanged(inDir, outDir, targetExt, previous.fileHashes(), nextFileHashes);
    } else {
      plan = planFull(inDir, outDir, targetExt);
      for (Pair pair : plan.toConvert()) {
        nextFileHashes.put(pair.source().getFileName().toString(), sha256File(pair.source()));
      }
    }

    for (Path stale : plan.toDelete()) {
      Files.deleteIfExists(stale);
    }
    if (!plan.toConvert().isEmpty()) {
      Path pairsFile = getTemporaryDir().toPath().resolve(PAIRS_FILE_NAME);
      Files.createDirectories(pairsFile.getParent());
      StringBuilder sb = new StringBuilder();
      for (Pair pair : plan.toConvert()) {
        sb.append(pair.source().toAbsolutePath()).append('\t').append(pair.target().toAbsolutePath()).append('\n');
      }
      Files.writeString(pairsFile, sb.toString(), StandardCharsets.UTF_8);

      String basisu = getBasisuExecutable().getOrElse("").trim();
      getExecOperations()
          .javaexec(spec -> {
            spec.getMainClass().set(CONVERTER_MAIN_CLASS);
            spec.classpath(getConverterClasspath());
            spec.jvmArgs("-esa", "-ea", "-Xmx4g", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
            if (!basisu.isEmpty()) {
              spec.jvmArgs("-Dbasisu.path=" + basisu);
            }
            List<String> args = new ArrayList<>(convertArgs.size() + 3);
            args.add("--files");
            args.add(pairsFile.toAbsolutePath().toString());
            args.addAll(convertArgs);
            args.add("-force");
            spec.args(args);
          });
    }

    writeStamp(stampFile, new BatchStamp(toolHash, nextFileHashes));
  }

  static BatchStamp readStamp(Path stampFile) throws IOException {
    if (!Files.isRegularFile(stampFile)) {
      return new BatchStamp("", Map.of());
    }
    List<String> lines = Files.readAllLines(stampFile, StandardCharsets.UTF_8);
    if (lines.isEmpty() || !lines.getFirst().startsWith(STAMP_TOOL_PREFIX)) {
      return new BatchStamp("", Map.of());
    }
    String toolFingerprint = lines.getFirst().substring(STAMP_TOOL_PREFIX.length()).trim();
    Map<String, String> fileHashes = new TreeMap<>();
    for (int i = 1; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.isBlank()) {
        continue;
      }
      if (!line.startsWith(STAMP_FILE_PREFIX)) {
        return new BatchStamp("", Map.of());
      }
      String rest = line.substring(STAMP_FILE_PREFIX.length());
      int tab = rest.indexOf('\t');
      if (tab <= 0 || tab + 1 >= rest.length()) {
        return new BatchStamp("", Map.of());
      }
      fileHashes.put(rest.substring(0, tab), rest.substring(tab + 1));
    }
    return new BatchStamp(toolFingerprint, fileHashes);
  }

  static void writeStamp(Path stampFile, BatchStamp stamp) throws IOException {
    Path parent = stampFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    StringBuilder sb = new StringBuilder();
    sb.append(STAMP_TOOL_PREFIX).append(stamp.toolFingerprint()).append('\n');
    Map<String, String> sorted = new TreeMap<>(stamp.fileHashes());
    for (Map.Entry<String, String> entry : sorted.entrySet()) {
      sb.append(STAMP_FILE_PREFIX).append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
    }
    Files.writeString(stampFile, sb.toString(), StandardCharsets.UTF_8);
  }

  static String sha256File(Path file) throws IOException {
    MessageDigest digest = newSha256();
    digest.update(Files.readAllBytes(file));
    return HexFormat.of().formatHex(digest.digest());
  }

  private static MessageDigest newSha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
    }
  }

  static String computeToolFingerprint(Iterable<File> classpathFiles, List<String> convertArgs, boolean useBasisu)
      throws IOException {
    MessageDigest digest = newSha256();
    digest.update((byte) (useBasisu ? 1 : 0));
    digest.update((byte) 0);
    for (String arg : convertArgs) {
      byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
      digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
      digest.update((byte) ':');
      digest.update(bytes);
      digest.update((byte) 0);
    }

    List<Path> sorted = new ArrayList<>();
    for (File file : classpathFiles) {
      sorted.add(file.toPath().toAbsolutePath().normalize());
    }
    sorted.sort(Comparator.comparing(Path::toString));

    for (Path entry : sorted) {
      if (Files.isRegularFile(entry)) {
        updateDigestWithFile(digest, entry.getFileName().toString(), entry);
      } else if (Files.isDirectory(entry)) {
        try (Stream<Path> walk = Files.walk(entry)) {
          List<Path> files = walk.filter(Files::isRegularFile).sorted(Comparator.comparing(Path::toString)).toList();
          for (Path file : files) {
            updateDigestWithFile(digest, entry.relativize(file).toString(), file);
          }
        }
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static void updateDigestWithFile(MessageDigest digest, String label, Path file) throws IOException {
    digest.update(label.getBytes(StandardCharsets.UTF_8));
    digest.update((byte) 0);
    digest.update(Files.readAllBytes(file));
    digest.update((byte) 0);
  }

  static BatchPlan planMissingOrChanged(
      Path inputDir,
      Path outputDir,
      String targetExt,
      Map<String, String> previousFileHashes,
      Map<String, String> updatedFileHashesOut)
      throws IOException {
    List<Path> sources = listTopLevelPngs(inputDir);
    List<Pair> toConvert = new ArrayList<>();
    Set<String> expectedNames = new LinkedHashSet<>();
    for (Path source : sources) {
      String fileName = source.getFileName().toString();
      String hash = sha256File(source);
      updatedFileHashesOut.put(fileName, hash);
      Path target = targetPathFor(outputDir, source, targetExt);
      expectedNames.add(target.getFileName().toString());
      if (!Files.exists(target) || !hash.equals(previousFileHashes.get(fileName))) {
        toConvert.add(new Pair(source, target));
      }
    }
    List<Path> toDelete = findUnexpectedOutputs(outputDir, expectedNames);
    return new BatchPlan(toConvert, toDelete);
  }

  static String resolveTargetExtension(List<String> convertArgs) {
    for (int i = 0; i < convertArgs.size(); i++) {
      if ("-format".equals(convertArgs.get(i)) && i + 1 < convertArgs.size()) {
        return convertArgs.get(i + 1);
      }
    }
    return DEFAULT_TARGET_EXT;
  }

  static BatchPlan planFull(Path inputDir, Path outputDir, String targetExt) throws IOException {
    List<Path> sources = listTopLevelPngs(inputDir);
    List<Pair> toConvert = new ArrayList<>(sources.size());
    Set<String> expectedNames = new LinkedHashSet<>();
    for (Path source : sources) {
      Path target = targetPathFor(outputDir, source, targetExt);
      expectedNames.add(target.getFileName().toString());
      toConvert.add(new Pair(source, target));
    }
    List<Path> toDelete = findUnexpectedOutputs(outputDir, expectedNames);
    return new BatchPlan(toConvert, toDelete);
  }

  static BatchPlan planIncremental(
      Path inputDir, Path outputDir, String targetExt, List<Path> changedFiles, List<Path> removedFiles)
      throws IOException {
    Path normalizedIn = inputDir.toAbsolutePath().normalize();
    List<Path> sources = listTopLevelPngs(normalizedIn);
    Set<String> expectedNames = new LinkedHashSet<>();
    for (Path source : sources) {
      expectedNames.add(targetPathFor(outputDir, source, targetExt).getFileName().toString());
    }

    Map<Path, Pair> toConvert = new LinkedHashMap<>();
    for (Path changed : changedFiles) {
      Path norm = changed.toAbsolutePath().normalize();
      if (isTopLevelPng(normalizedIn, norm) && Files.isRegularFile(norm)) {
        Path target = targetPathFor(outputDir, norm, targetExt);
        toConvert.put(norm, new Pair(norm, target));
      }
    }
    for (Path source : sources) {
      Path target = targetPathFor(outputDir, source, targetExt);
      if (!Files.exists(target)) {
        toConvert.putIfAbsent(source, new Pair(source, target));
      }
    }

    Set<Path> toDelete = new LinkedHashSet<>();
    for (Path removed : removedFiles) {
      Path norm = removed.toAbsolutePath().normalize();
      if (isTopLevelPng(normalizedIn, norm)) {
        Path target = targetPathFor(outputDir, norm, targetExt);
        if (Files.exists(target)) {
          toDelete.add(target);
        }
      }
    }
    toDelete.addAll(findUnexpectedOutputs(outputDir, expectedNames));

    return new BatchPlan(List.copyOf(toConvert.values()), List.copyOf(toDelete));
  }

  private static List<Path> listTopLevelPngs(Path inputDir) throws IOException {
    if (!Files.isDirectory(inputDir)) {
      return List.of();
    }
    try (Stream<Path> stream = Files.list(inputDir)) {
      return stream
          .map(p -> p.toAbsolutePath().normalize())
          .filter(Files::isRegularFile)
          .filter(p -> p.getFileName().toString().endsWith(".png"))
          .sorted(Comparator.comparing(p -> p.getFileName().toString()))
          .toList();
    }
  }

  private static boolean isTopLevelPng(Path normalizedInputDir, Path normalizedFile) {
    Path parent = normalizedFile.getParent();
    return parent != null
        && parent.equals(normalizedInputDir)
        && normalizedFile.getFileName().toString().endsWith(".png");
  }

  private static Path targetPathFor(Path outputDir, Path sourcePng, String targetExt) {
    String fileName = sourcePng.getFileName().toString();
    int dot = fileName.lastIndexOf('.');
    String baseName = dot >= 0 ? fileName.substring(0, dot) : fileName;
    return outputDir.resolve(baseName + "." + targetExt);
  }

  private static List<Path> findUnexpectedOutputs(Path outputDir, Set<String> expectedNames) throws IOException {
    if (!Files.isDirectory(outputDir)) {
      return List.of();
    }
    try (Stream<Path> stream = Files.list(outputDir)) {
      return stream
          .filter(Files::isRegularFile)
          .filter(p -> !expectedNames.contains(p.getFileName().toString()))
          .sorted(Comparator.comparing(p -> p.getFileName().toString()))
          .toList();
    }
  }
}
