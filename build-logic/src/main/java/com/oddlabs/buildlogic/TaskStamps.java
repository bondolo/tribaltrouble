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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/// Shared SHA-256 content-hashing and stamp-file utilities for cacheable, incremental asset baker tasks.
final class TaskStamps {
  private static final String STAMP_TOOL_PREFIX = "tool=";
  private static final String STAMP_FILE_PREFIX = "file=";

  record BatchStamp(String toolFingerprint, Map<String, String> fileHashes) {}

  private TaskStamps() {}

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

  static MessageDigest newSha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
    }
  }

  static String computeToolFingerprint(Iterable<File> classpathFiles, List<String> args, boolean flag)
      throws IOException {
    MessageDigest digest = newSha256();
    digest.update((byte) (flag ? 1 : 0));
    digest.update((byte) 0);
    for (String arg : args) {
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
}
