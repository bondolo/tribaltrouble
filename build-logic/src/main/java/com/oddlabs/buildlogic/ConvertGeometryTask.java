package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

/// Cacheably converts XML geometry definitions to `.binsprite` files and emits `geometry-bounds.json`.
@CacheableTask
public abstract class ConvertGeometryTask extends DefaultTask {
  private static final String CONVERTER_MAIN_CLASS = "com.oddlabs.converter.ConvertToBinary";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getSourceDir();

  @Input
  public abstract Property<String> getXmlFileName();

  @OutputDirectory
  public abstract DirectoryProperty getOutputDir();

  @OutputFile
  public abstract RegularFileProperty getBoundsFile();

  @TaskAction
  public void convert() throws IOException {
    Path srcDir = getSourceDir().get().getAsFile().toPath();
    Path outDir = getOutputDir().get().getAsFile().toPath();
    Path bounds = getBoundsFile().get().getAsFile().toPath();

    cleanDirectory(outDir);
    Path boundsParent = bounds.getParent();
    if (boundsParent != null) {
      Files.createDirectories(boundsParent);
    }

    getExecOperations()
        .javaexec(spec -> {
          spec.getMainClass().set(CONVERTER_MAIN_CLASS);
          spec.classpath(getConverterClasspath());
          spec.jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
          spec.args(
              getXmlFileName().get(),
              srcDir.toAbsolutePath().toString(),
              outDir.toAbsolutePath().toString(),
              bounds.toAbsolutePath().toString());
        });
  }

  static void cleanDirectory(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (Stream<Path> walk = Files.walk(dir)) {
        List<Path> entries = walk.sorted(Comparator.reverseOrder()).toList();
        for (Path entry : entries) {
          Files.delete(entry);
        }
      }
    }
    Files.createDirectories(dir);
  }
}
