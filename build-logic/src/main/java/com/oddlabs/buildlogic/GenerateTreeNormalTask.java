package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

/// Cacheably generates a tangent normal map for a single tree sheet via `com.oddlabs.imageutil.TreeNormalMapGenerator`.
@CacheableTask
public abstract class GenerateTreeNormalTask extends DefaultTask {
  private static final String GENERATOR_MAIN_CLASS = "com.oddlabs.imageutil.TreeNormalMapGenerator";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @InputFile
  @PathSensitive(PathSensitivity.NAME_ONLY)
  public abstract RegularFileProperty getInputFile();

  @Input
  public abstract Property<String> getStrength();

  @OutputFile
  public abstract RegularFileProperty getNormalOutput();

  @TaskAction
  public void generate() throws IOException {
    Path input = getInputFile().get().getAsFile().toPath();
    Path normalOut = getNormalOutput().get().getAsFile().toPath();

    ensureParent(normalOut);

    getExecOperations()
        .javaexec(spec -> {
          spec.getMainClass().set(GENERATOR_MAIN_CLASS);
          spec.classpath(getConverterClasspath());
          spec.jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
          spec.args(input.toAbsolutePath().toString(), normalOut.toAbsolutePath().toString(), getStrength().get());
        });
  }

  private static void ensureParent(Path file) throws IOException {
    Path parent = file.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
  }
}
