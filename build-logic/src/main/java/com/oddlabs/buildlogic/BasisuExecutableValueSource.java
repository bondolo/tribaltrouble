package com.oddlabs.buildlogic;

import java.io.File;
import java.util.Locale;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

/// Resolves the `basisu` executable path lazily in a configuration-cache-safe way.
public abstract class BasisuExecutableValueSource
    implements ValueSource<String, BasisuExecutableValueSource.Parameters> {

  /// Parameters supplied to {@link BasisuExecutableValueSource}.
  public interface Parameters extends ValueSourceParameters {
    Property<String> getConfiguredPath();

    Property<String> getPathEnv();

    Property<String> getOsName();
  }

  @Override
  public String obtain() {
    String configured = getParameters().getConfiguredPath().getOrElse("");
    String pathEnv = getParameters().getPathEnv().getOrElse("");
    String osName = getParameters().getOsName().getOrElse("");
    return resolveExecutable(configured, pathEnv, osName);
  }

  static String resolveExecutable(String configuredPath, String pathEnv, String osName) {
    String trimmed = configuredPath.trim();
    if (!trimmed.isEmpty()) {
      return trimmed;
    }
    String executableName = osName.toLowerCase(Locale.ROOT).contains("win") ? "basisu.exe" : "basisu";
    if (pathEnv.isBlank()) {
      return "";
    }
    int start = 0;
    while (start <= pathEnv.length()) {
      int sep = pathEnv.indexOf(File.pathSeparatorChar, start);
      int end = sep >= 0 ? sep : pathEnv.length();
      String entry = pathEnv.substring(start, end);
      if (!entry.isBlank()) {
        File candidate = new File(entry, executableName);
        if (candidate.isFile() && candidate.canExecute()) {
          return candidate.getAbsolutePath();
        }
      }
      if (sep < 0) {
        break;
      }
      start = sep + 1;
    }
    return "";
  }
}
