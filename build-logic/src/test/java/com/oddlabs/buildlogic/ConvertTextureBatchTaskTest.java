package com.oddlabs.buildlogic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link ConvertTextureBatchTask}, {@link BasisuExecutableValueSource}, and {@link
/// AssetPipelinePlugin}.
@NullMarked
final class ConvertTextureBatchTaskTest {

  @Test
  void resolveTargetExtensionUsesFormatArgOrDefaultsToDds() {
    assertEquals("png", ConvertTextureBatchTask.resolveTargetExtension(List.of("-color", "-flip", "-format", "png")));
    assertEquals("dds", ConvertTextureBatchTask.resolveTargetExtension(List.of("-color", "-flip", "-format", "dds")));
    assertEquals("dds", ConvertTextureBatchTask.resolveTargetExtension(List.of("-color", "-flip")));
    assertEquals("dds", ConvertTextureBatchTask.resolveTargetExtension(List.of("-color", "-format")));
  }

  @Test
  void planFullConvertsTopLevelPngsAndDeletesUnexpectedOutputs(@TempDir Path tempDir) throws IOException {
    Path inDir = tempDir.resolve("in");
    Path outDir = tempDir.resolve("out");
    Files.createDirectories(inDir.resolve("nested"));
    Files.createDirectories(outDir);
    Files.writeString(inDir.resolve("a.png"), "a");
    Files.writeString(inDir.resolve("b.png"), "b");
    Files.writeString(inDir.resolve("notes.txt"), "skip");
    Files.writeString(inDir.resolve("nested/c.png"), "skip");
    Files.writeString(outDir.resolve("orphan.dds"), "stale");
    Files.writeString(outDir.resolve("a.png"), "wrong-ext");
    Files.writeString(outDir.resolve("a.dds"), "keep-target-name");

    ConvertTextureBatchTask.BatchPlan plan = ConvertTextureBatchTask.planFull(inDir, outDir, "dds");
    assertEquals(2, plan.toConvert().size());
    assertEquals(outDir.resolve("a.dds"), plan.toConvert().get(0).target());
    assertEquals(outDir.resolve("b.dds"), plan.toConvert().get(1).target());
    assertEquals(List.of(outDir.resolve("a.png"), outDir.resolve("orphan.dds")), plan.toDelete());
  }

  @Test
  void planIncrementalConvertsOnlyChangedAndMissingAndDeletesRemoved(@TempDir Path tempDir) throws IOException {
    Path inDir = tempDir.resolve("in");
    Path outDir = tempDir.resolve("out");
    Files.createDirectories(inDir);
    Files.createDirectories(outDir);

    Path aPng = inDir.resolve("a.png");
    Path bPng = inDir.resolve("b.png");
    Path cPng = inDir.resolve("c.png");
    Path dPng = inDir.resolve("d.png");
    Files.writeString(aPng, "a");
    Files.writeString(bPng, "b");
    Files.writeString(cPng, "c");
    Files.writeString(outDir.resolve("a.dds"), "existing-a");
    Files.writeString(outDir.resolve("b.dds"), "existing-b");
    Files.writeString(outDir.resolve("d.dds"), "stale-d");

    // b.png modified, c.png missing target (not even in changedFiles), d.png removed, a.png untouched
    ConvertTextureBatchTask.BatchPlan plan =
        ConvertTextureBatchTask.planIncremental(inDir, outDir, "dds", List.of(bPng), List.of(dPng));

    assertEquals(
        List.of(bPng.toAbsolutePath().normalize(), cPng.toAbsolutePath().normalize()),
        plan.toConvert().stream().map(ConvertTextureBatchTask.Pair::source).toList());
    assertEquals(List.of(outDir.resolve("d.dds")), plan.toDelete());

    // When nothing changed and all targets exist, no conversion is scheduled
    Files.writeString(outDir.resolve("c.dds"), "existing-c");
    Files.deleteIfExists(outDir.resolve("d.dds"));
    ConvertTextureBatchTask.BatchPlan emptyPlan =
        ConvertTextureBatchTask.planIncremental(inDir, outDir, "dds", List.of(), List.of());
    assertTrue(emptyPlan.toConvert().isEmpty());
    assertTrue(emptyPlan.toDelete().isEmpty());
  }

  @Test
  void basisuValueSourceResolvesOverrideOrPath(@TempDir Path tempDir) throws IOException {
    assertEquals("/custom/basisu", BasisuExecutableValueSource.resolveExecutable(" /custom/basisu ", "", "Mac OS X"));

    Path binDir = tempDir.resolve("bin");
    Files.createDirectories(binDir);
    Path exe = binDir.resolve("basisu");
    Files.writeString(exe, "#!/bin/sh\n");
    Files.setPosixFilePermissions(exe, PosixFilePermissions.fromString("rwxr-xr-x"));

    assertEquals(
        exe.toFile().getAbsolutePath(),
        BasisuExecutableValueSource.resolveExecutable("", binDir.toString(), "Mac OS X"));
    assertEquals(
        "", BasisuExecutableValueSource.resolveExecutable("", tempDir.resolve("empty").toString(), "Mac OS X"));
  }

  @Test
  void pluginWiresExtensionOntoBatchAndSingleTasks(@TempDir Path tempDir) {
    Project project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build();
    project.getPlugins().apply(AssetPipelinePlugin.class);

    AssetPipelineExtension ext = project.getExtensions().getByType(AssetPipelineExtension.class);
    ext.getBasisuExecutable().set("/opt/local/bin/basisu");
    ext.getConverterClasspath().from(tempDir.resolve("tools.jar"));

    ConvertTextureBatchTask batch = project.getTasks().register("batchTex", ConvertTextureBatchTask.class).get();
    ConvertSingleTextureTask single = project.getTasks().register("singleTex", ConvertSingleTextureTask.class).get();

    assertNotNull(batch);
    assertEquals("/opt/local/bin/basisu", batch.getBasisuExecutable().get());
    assertTrue(batch.getUseBasisu().get());
    assertEquals(1, batch.getConverterClasspath().getFiles().size());
    assertTrue(
        batch.getStampFile().get().getAsFile().toPath().endsWith(Path.of("build/stamps/textures/batchTex.sha256")));

    assertNotNull(single);
    assertEquals("/opt/local/bin/basisu", single.getBasisuExecutable().get());
    assertTrue(single.getUseBasisu().get());
    assertEquals(1, single.getConverterClasspath().getFiles().size());

    ext.getBasisuExecutable().set("");
    assertFalse(batch.getUseBasisu().get());
    assertFalse(single.getUseBasisu().get());
  }

  @Test
  void stampRoundTripsToolAndFileHashes(@TempDir Path tempDir) throws IOException {
    Path stampFile = tempDir.resolve("stamps/models.sha256");
    ConvertTextureBatchTask.BatchStamp missing = ConvertTextureBatchTask.readStamp(stampFile);
    assertEquals("", missing.toolFingerprint());
    assertTrue(missing.fileHashes().isEmpty());

    ConvertTextureBatchTask.BatchStamp expected =
        new ConvertTextureBatchTask.BatchStamp("deadbeef", Map.of("a.png", "111", "b.png", "222"));
    ConvertTextureBatchTask.writeStamp(stampFile, expected);
    ConvertTextureBatchTask.BatchStamp actual = ConvertTextureBatchTask.readStamp(stampFile);
    assertEquals(expected, actual);
  }

  @Test
  void planMissingOrChangedRebuildsOnlyMissingOrContentChanged(@TempDir Path tempDir) throws IOException {
    Path inDir = tempDir.resolve("in");
    Path outDir = tempDir.resolve("out");
    Files.createDirectories(inDir);
    Files.createDirectories(outDir);

    Instant older = Instant.parse("2026-01-01T00:00:00Z");
    Instant newer = Instant.parse("2026-01-02T00:00:00Z");

    // a.png has identical content to previous hash even with newer mtime -> skip
    Path aPng = inDir.resolve("a.png");
    Path aDds = outDir.resolve("a.dds");
    Files.writeString(aPng, "a-same");
    Files.writeString(aDds, "a-out");
    Files.setLastModifiedTime(aPng, FileTime.from(newer));
    Files.setLastModifiedTime(aDds, FileTime.from(older));

    // b.png missing target -> rebuild
    Path bPng = inDir.resolve("b.png");
    Files.writeString(bPng, "b");

    // c.png content changed even with older mtime -> rebuild
    Path cPng = inDir.resolve("c.png");
    Path cDds = outDir.resolve("c.dds");
    Files.writeString(cPng, "c-v2");
    Files.writeString(cDds, "c-out");
    Files.setLastModifiedTime(cPng, FileTime.from(older));
    Files.setLastModifiedTime(cDds, FileTime.from(newer));

    Path orphan = outDir.resolve("orphan.dds");
    Files.writeString(orphan, "stale");

    Map<String, String> previousHashes =
        Map.of(
            "a.png", ConvertTextureBatchTask.sha256File(aPng),
            "b.png", ConvertTextureBatchTask.sha256File(bPng),
            "c.png", "old-hash-for-c");
    Map<String, String> updatedHashes = new TreeMap<>();

    ConvertTextureBatchTask.BatchPlan plan =
        ConvertTextureBatchTask.planMissingOrChanged(inDir, outDir, "dds", previousHashes, updatedHashes);
    assertEquals(
        List.of(bPng.toAbsolutePath().normalize(), cPng.toAbsolutePath().normalize()),
        plan.toConvert().stream().map(ConvertTextureBatchTask.Pair::source).toList());
    assertEquals(List.of(orphan), plan.toDelete());
    assertEquals(3, updatedHashes.size());
    assertEquals(ConvertTextureBatchTask.sha256File(cPng), updatedHashes.get("c.png"));
  }

  @Test
  void computeToolFingerprintChangesOnClasspathArgsOrBasisuFlag(@TempDir Path tempDir) throws IOException {
    Path jar = tempDir.resolve("tools.jar");
    Files.writeString(jar, "v1");
    List<String> args = List.of("-color", "-flip", "-mipmaps", "-format", "dds");

    String base = ConvertTextureBatchTask.computeToolFingerprint(List.of(jar.toFile()), args, true);
    String repeat = ConvertTextureBatchTask.computeToolFingerprint(List.of(jar.toFile()), args, true);
    assertEquals(base, repeat);

    String noBasisu = ConvertTextureBatchTask.computeToolFingerprint(List.of(jar.toFile()), args, false);
    assertNotEquals(base, noBasisu);

    String diffArgs =
        ConvertTextureBatchTask.computeToolFingerprint(List.of(jar.toFile()), List.of("-data", "-flip"), true);
    assertNotEquals(base, diffArgs);

    Files.writeString(jar, "v2");
    String diffJar = ConvertTextureBatchTask.computeToolFingerprint(List.of(jar.toFile()), args, true);
    assertNotEquals(base, diffJar);
  }
}
