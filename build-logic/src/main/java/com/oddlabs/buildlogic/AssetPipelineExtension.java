package com.oddlabs.buildlogic;

import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;

/// Extension configuring shared classpath and `basisu` executable settings for asset pipeline tasks.
public interface AssetPipelineExtension {
  ConfigurableFileCollection getConverterClasspath();

  Property<String> getBasisuExecutable();
}
