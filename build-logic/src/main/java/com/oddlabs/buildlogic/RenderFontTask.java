package com.oddlabs.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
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

/// Cacheably renders a TTF font atlas and metadata file via `com.oddlabs.fontutil.FontRenderer`.
@CacheableTask
public abstract class RenderFontTask extends DefaultTask {
  private static final String FONT_RENDERER_MAIN_CLASS = "com.oddlabs.fontutil.FontRenderer";

  @Inject
  protected abstract ExecOperations getExecOperations();

  @Classpath
  public abstract ConfigurableFileCollection getConverterClasspath();

  @InputFile
  @PathSensitive(PathSensitivity.NAME_ONLY)
  public abstract RegularFileProperty getTtfFile();

  @Input
  public abstract Property<Integer> getFontSize();

  @Input
  public abstract Property<Integer> getMaxWidth();

  @Input
  public abstract Property<Integer> getMaxHeight();

  @Input
  public abstract Property<Integer> getSupersample();

  @Input
  public abstract Property<String> getFontTexClasspath();

  @Input
  public abstract Property<String> getExtraGlyphs();

  @OutputFile
  public abstract RegularFileProperty getFontInfoFile();

  @OutputFile
  public abstract RegularFileProperty getPngFile();

  @TaskAction
  public void render() throws IOException {
    Path ttf = getTtfFile().get().getAsFile().toPath();
    Path fontInfo = getFontInfoFile().get().getAsFile().toPath();
    Path png = getPngFile().get().getAsFile().toPath();
    Path fontInfoDir = fontInfo.getParent();
    Path pngDir = png.getParent();
    if (fontInfoDir != null) {
      Files.createDirectories(fontInfoDir);
    }
    if (pngDir != null) {
      Files.createDirectories(pngDir);
    }

    String codepoints = encodeExtraGlyphCodepoints(getExtraGlyphs().get());
    getExecOperations()
        .javaexec(spec -> {
          spec.getMainClass().set(FONT_RENDERER_MAIN_CLASS);
          spec.classpath(getConverterClasspath());
          spec.jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED");
          spec.args(
              ttf.toAbsolutePath().toString(),
              getFontSize().get().toString(),
              getMaxWidth().get().toString(),
              getMaxHeight().get().toString(),
              getSupersample().get().toString(),
              fontInfoDir != null ? fontInfoDir.toAbsolutePath().toString() : ".",
              pngDir != null ? pngDir.toAbsolutePath().toString() : ".",
              getFontTexClasspath().get(),
              codepoints);
        });
  }

  /// Encodes glyph characters as comma-separated ASCII hex codepoints for platform-safe argv passing.
  static String encodeExtraGlyphCodepoints(String extraGlyphs) {
    return extraGlyphs.codePoints().mapToObj(Integer::toHexString).collect(Collectors.joining(","));
  }
}
