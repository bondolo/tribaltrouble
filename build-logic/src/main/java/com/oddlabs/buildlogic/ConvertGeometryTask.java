package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

/// Incrementally and cacheably converts XML and glTF 2.0 (`.glb` / `.gltf`) geometry definitions and emits
/// `geometry-bounds.json`.
@CacheableTask
public abstract class ConvertGeometryTask extends DefaultTask {
  private static final String CONVERTER_MAIN_CLASS = "com.oddlabs.converter.ConvertToBinary";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @Optional
  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getSourceDir();

  @Optional
  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getModelsDir();

  @Optional
  @Input
  public abstract Property<String> getXmlFileName();

  @OutputDirectory
  public abstract DirectoryProperty getOutputDir();

  @OutputFile
  public abstract RegularFileProperty getBoundsFile();

  @OutputFile
  public abstract RegularFileProperty getStampFile();

  @TaskAction
  public void convert() throws IOException {
    Path srcDir = getSourceDir().isPresent() ? getSourceDir().get().getAsFile().toPath() : null;
    Path modelsDir = getModelsDir().isPresent() ? getModelsDir().get().getAsFile().toPath() : null;
    boolean hasXmlDir = srcDir != null && Files.isDirectory(srcDir);
    boolean hasModelsDir = modelsDir != null && Files.isDirectory(modelsDir);
    if (!hasXmlDir && !hasModelsDir) {
      throw new GradleException(
          "ConvertGeometryTask requires at least one existing input directory (sourceDir or modelsDir)");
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

    String xmlName = getXmlFileName().getOrElse("geometry.xml");
    String toolHash = TaskStamps.computeToolFingerprint(getConverterClasspath().getFiles(), List.of(xmlName), false);

    List<String> converterArgs = new ArrayList<>(12);
    converterArgs.add("--out");
    converterArgs.add(outDir.toAbsolutePath().toString());
    converterArgs.add("--bounds");
    converterArgs.add(bounds.toAbsolutePath().toString());
    converterArgs.add("--stamp");
    converterArgs.add(stamp.toAbsolutePath().toString());
    converterArgs.add("--tool-hash");
    converterArgs.add(toolHash);
    if (hasXmlDir) {
      converterArgs.add("--xml-dir");
      converterArgs.add(srcDir.toAbsolutePath().toString());
      converterArgs.add("--xml-file");
      converterArgs.add(xmlName);
    }
    if (hasModelsDir) {
      converterArgs.add("--models-dir");
      converterArgs.add(modelsDir.toAbsolutePath().toString());
    }

    getExecOperations()
        .javaexec(spec -> {
          spec.getMainClass().set(CONVERTER_MAIN_CLASS);
          spec.classpath(getConverterClasspath());
          spec.jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
          spec.args(converterArgs);
        });
  }
}
