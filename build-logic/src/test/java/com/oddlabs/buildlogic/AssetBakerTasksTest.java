package com.oddlabs.buildlogic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Unit tests for {@link RenderFontTask}, {@link GenerateTreeNormalTask}, and {@link ConvertGeometryTask}.
@NullMarked
final class AssetBakerTasksTest {

  @Test
  void encodeExtraGlyphCodepointsProducesAsciiHexList() {
    assertEquals("", RenderFontTask.encodeExtraGlyphCodepoints(""));
    assertEquals("41,2026,221e", RenderFontTask.encodeExtraGlyphCodepoints("A…∞"));
    assertEquals("2318,1f600", RenderFontTask.encodeExtraGlyphCodepoints("⌘😀"));
  }

  @Test
  void cleanDirectoryRemovesNestedContentAndRecreatesRoot(@TempDir Path tempDir) throws IOException {
    Path outDir = tempDir.resolve("geometry_bin");
    Files.createDirectories(outDir.resolve("vikings"));
    Files.writeString(outDir.resolve("vikings/peon.binsprite"), "old");
    Files.writeString(outDir.resolve("stale.bin"), "old");

    ConvertGeometryTask.cleanDirectory(outDir);

    assertTrue(Files.isDirectory(outDir));
    assertFalse(Files.exists(outDir.resolve("vikings")));
    assertFalse(Files.exists(outDir.resolve("stale.bin")));
  }

  @Test
  void pluginWiresConverterClasspathOntoAllBakerTasks(@TempDir Path tempDir) {
    Project project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build();
    project.getPlugins().apply(AssetPipelinePlugin.class);

    AssetPipelineExtension ext = project.getExtensions().getByType(AssetPipelineExtension.class);
    ext.getConverterClasspath().from(tempDir.resolve("tools.jar"));

    RenderFontTask fontTask = project.getTasks().register("renderFont", RenderFontTask.class).get();
    GenerateTreeNormalTask treeTask = project.getTasks().register("genTrees", GenerateTreeNormalTask.class).get();
    ConvertGeometryTask geomTask = project.getTasks().register("genGeom", ConvertGeometryTask.class).get();

    assertEquals(1, fontTask.getConverterClasspath().getFiles().size());
    assertEquals(1, treeTask.getConverterClasspath().getFiles().size());
    assertEquals(1, geomTask.getConverterClasspath().getFiles().size());
  }
}
