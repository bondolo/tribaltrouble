package com.oddlabs.buildlogic;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.provider.Provider;

/// Gradle plugin providing shared configuration for cacheable, incremental asset pipeline tasks.
public final class AssetPipelinePlugin implements Plugin<Project> {
  static final String EXTENSION_NAME = "assetPipeline";

  @Override
  public void apply(Project project) {
    AssetPipelineExtension extension = project.getExtensions().create(EXTENSION_NAME, AssetPipelineExtension.class);

    Provider<String> basisuProvider =
        project
            .getProviders()
            .of(
                BasisuExecutableValueSource.class,
                spec -> {
                  spec.getParameters()
                      .getConfiguredPath()
                      .set(project.getProviders().gradleProperty("basisuPath").orElse(""));
                  spec.getParameters().getPathEnv().set(project.getProviders().environmentVariable("PATH").orElse(""));
                  spec.getParameters().getOsName().set(project.getProviders().systemProperty("os.name").orElse(""));
                });
    extension.getBasisuExecutable().convention(basisuProvider);

    Provider<Boolean> useBasisu = extension.getBasisuExecutable().map(path -> !path.isBlank());

    project
        .getTasks()
        .withType(ConvertTextureBatchTask.class)
        .configureEach(task -> {
          task.getConverterClasspath().from(extension.getConverterClasspath());
          task.getBasisuExecutable().set(extension.getBasisuExecutable());
          task.getUseBasisu().set(useBasisu);
          task.getStampFile()
              .convention(
                  project.getLayout().getBuildDirectory().file("stamps/textures/" + task.getName() + ".sha256"));
        });

    project
        .getTasks()
        .withType(ConvertSingleTextureTask.class)
        .configureEach(task -> {
          task.getConverterClasspath().from(extension.getConverterClasspath());
          task.getBasisuExecutable().set(extension.getBasisuExecutable());
          task.getUseBasisu().set(useBasisu);
        });

    project
        .getTasks()
        .withType(RenderFontTask.class)
        .configureEach(task -> task.getConverterClasspath().from(extension.getConverterClasspath()));

    project
        .getTasks()
        .withType(GenerateTreeNormalTask.class)
        .configureEach(task -> task.getConverterClasspath().from(extension.getConverterClasspath()));

    project
        .getTasks()
        .withType(ConvertGeometryTask.class)
        .configureEach(task -> {
          task.getConverterClasspath().from(extension.getConverterClasspath());
          task.getXmlFileName().convention("geometry.xml");
          task.getStampFile()
              .convention(
                  project.getLayout().getBuildDirectory().file("stamps/geometry/" + task.getName() + ".sha256"));
        });
  }
}
