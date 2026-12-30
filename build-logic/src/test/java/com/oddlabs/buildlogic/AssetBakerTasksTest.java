package com.oddlabs.buildlogic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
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
  void pluginWiresConverterClasspathOntoAllBakerTasks(@TempDir Path tempDir) throws IOException {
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
    assertFalse(geomTask.getSourceDir().isPresent(), "sourceDir must be optional for post-XML pure-glTF builds");
    assertFalse(geomTask.getModelsDir().isPresent());
    assertEquals("geometry.xml", geomTask.getXmlFileName().get());
    assertTrue(
        geomTask.getStampFile().get().getAsFile().toPath().endsWith(Path.of("stamps", "geometry", "genGeom.sha256")));

    // Verify ConvertGeometryTask fails fast when neither sourceDir nor modelsDir exists
    geomTask.getOutputDir().set(tempDir.resolve("out").toFile());
    geomTask.getBoundsFile().set(tempDir.resolve("bounds.json").toFile());
    org.junit.jupiter.api.Assertions.assertThrows(org.gradle.api.GradleException.class, geomTask::convert);

    Path models = tempDir.resolve("models");
    geomTask.getModelsDir().set(models.toFile());
    assertTrue(geomTask.getModelsDir().isPresent());
    assertEquals(models.toFile(), geomTask.getModelsDir().get().getAsFile());

    // Verify shared TaskStamps round-trip
    Path stampPath = tempDir.resolve("stamps/test.sha256");
    TaskStamps.BatchStamp written =
        new TaskStamps.BatchStamp("abc123", java.util.Map.of("warrior.png", "hash1", "peon.png", "hash2"));
    TaskStamps.writeStamp(stampPath, written);
    TaskStamps.BatchStamp reloaded = TaskStamps.readStamp(stampPath);
    assertEquals(written, reloaded);
  }
}
