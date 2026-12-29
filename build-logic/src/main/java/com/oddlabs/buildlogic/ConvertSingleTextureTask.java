package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

/// Cacheably converts a single PNG file via `com.oddlabs.imageutil.Convert`.
@CacheableTask
public abstract class ConvertSingleTextureTask extends DefaultTask {
  private static final String CONVERTER_MAIN_CLASS = "com.oddlabs.imageutil.Convert";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @InputFile
  @PathSensitive(PathSensitivity.NAME_ONLY)
  public abstract RegularFileProperty getInputFile();

  @OutputFile
  public abstract RegularFileProperty getOutputFile();

  @Input
  public abstract ListProperty<String> getConvertArgs();

  @Input
  public abstract Property<Boolean> getUseBasisu();

  @Internal
  public abstract Property<String> getBasisuExecutable();

  @TaskAction
  public void convert() throws IOException {
    Path inFile = getInputFile().get().getAsFile().toPath();
    Path outFile = getOutputFile().get().getAsFile().toPath();
    Path parent = outFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }

    List<String> convertArgs = getConvertArgs().get();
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
          args.add(inFile.toAbsolutePath().toString());
          args.addAll(convertArgs);
          args.add("-force");
          args.add(outFile.toAbsolutePath().toString());
          spec.args(args);
        });
  }
}
