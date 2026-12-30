package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

/// Incrementally and cacheably compiles glTF 2.0 (`.gltf` + `.bin` or `.glb`) assets into lean runtime `.glb` files and
/// emits `geometry-bounds.json`.
@CacheableTask
public abstract class ConvertGeometryTask extends DefaultTask {
  private static final String CONVERTER_MAIN_CLASS = "com.oddlabs.converter.ConvertToBinary";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getModelsDir();

  @OutputDirectory
  public abstract DirectoryProperty getOutputDir();

  @OutputFile
  public abstract RegularFileProperty getBoundsFile();

  @OutputFile
  public abstract RegularFileProperty getStampFile();

  @TaskAction
  public void convert() throws IOException {
    if (!getModelsDir().isPresent()) {
      throw new GradleException("ConvertGeometryTask requires modelsDir to be configured");
    }
    Path modelsDir = getModelsDir().get().getAsFile().toPath();
    if (!Files.isDirectory(modelsDir)) {
      throw new GradleException("ConvertGeometryTask modelsDir does not exist: " + modelsDir);
    }

    Path outDir = getOutputDir().get().getAsFile().toPath();
    Path bounds = getBoundsFile().get().getAsFile().toPath();
    Path stamp = getStampFile().get().getAsFile().toPath();
    Files.createDirectories(outDir);
    Path boundsParent = bounds.getParent();
    if (boundsParent != null) {
      Files.createDirectories(boundsParent);
    }
    Path stampParent = stamp.getParent();
    if (stampParent != null) {
      Files.createDirectories(stampParent);
    }

    String toolHash = TaskStamps.computeToolFingerprint(getConverterClasspath().getFiles(), List.of(), false);
    List<String> converterArgs =
        List.of(
            "--models-dir",
            modelsDir.toAbsolutePath().toString(),
            "--out",
            outDir.toAbsolutePath().toString(),
            "--bounds",
            bounds.toAbsolutePath().toString(),
            "--stamp",
            stamp.toAbsolutePath().toString(),
            "--tool-hash",
            toolHash);

    getExecOperations()
        .javaexec(spec -> {
          spec.getMainClass().set(CONVERTER_MAIN_CLASS);
          spec.classpath(getConverterClasspath());
          spec.jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
          spec.args(converterArgs);
        });
  }
}
