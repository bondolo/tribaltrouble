package com.oddlabs.imageutil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/// CLI Driver for TextureProcessor. Supports `--files <pairsFile>`, batch directory, or single-file mode.
public final class Convert {

  private static final String FILES_FLAG = "--files";

  static void main(String... args) {
    try {
      run(args);
    } catch (IOException | IllegalArgumentException e) {
      e.printStackTrace(System.err);
      System.exit(1);
    }
  }

  static void run(String[] args) throws IOException {
    if (args.length < 2) {
      throw new IllegalArgumentException(
          "Usage: Convert (--files <pairsFile> [operations...] | <infile/indir> [operations...] <outfile/outdir>)");
    }

    if (FILES_FLAG.equals(args[0])) {
      Path pairsFile = Path.of(args[1]);
      List<String> operations = new ArrayList<>(Arrays.asList(args).subList(2, args.length));
      List<TextureProcessor.SourceTarget> pairs = readPairsFile(pairsFile);
      TextureProcessor.processFiles(pairs.stream(), operations);
      return;
    }

    Path input = Path.of(args[0]);
    Path output = Path.of(args[args.length - 1]);
    List<String> operations = new ArrayList<>(Arrays.asList(args).subList(1, args.length - 1));

    if (Files.isDirectory(input)) {
      if (Files.exists(output) && !Files.isDirectory(output)) {
        throw new IllegalArgumentException("Input is a directory, but output is an existing file: " + output);
      }
      TextureProcessor.processBatch(input, operations, output);
    } else {
      if (Files.isDirectory(output)) {
        throw new IllegalArgumentException("Input is a file, but output is a directory: " + output);
      }
      IO.println("Converting " + input + " -> " + output);
      TextureProcessor.processFiles(Stream.of(new TextureProcessor.SourceTarget(input, output)), operations);
    }
  }

  static List<TextureProcessor.SourceTarget> readPairsFile(Path pairsFile) throws IOException {
    List<String> lines = Files.readAllLines(pairsFile, StandardCharsets.UTF_8);
    List<TextureProcessor.SourceTarget> pairs = new ArrayList<>(lines.size());
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i).trim();
      if (line.isEmpty()) {
        continue;
      }
      int tab = line.indexOf('\t');
      if (tab < 0) {
        throw new IllegalArgumentException("Malformed pair at line " + (i + 1) + ": missing tab separator");
      }
      String sourceText = line.substring(0, tab).trim();
      String targetText = line.substring(tab + 1).trim();
      if (sourceText.isEmpty() || targetText.isEmpty()) {
        throw new IllegalArgumentException("Malformed pair at line " + (i + 1) + ": empty source or target");
      }
      pairs.add(new TextureProcessor.SourceTarget(Path.of(sourceText), Path.of(targetText)));
    }
    return pairs;
  }
}
