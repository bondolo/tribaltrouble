package com.oddlabs.tt.base.global;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Build-time application version and source commit metadata loaded from generated resources.
public final class BuildInfo {
  static final String RESOURCE_NAME = "build-info.properties";
  static final String DEFAULT_VERSION = "dev";
  static final String KEY_VERSION = "version";
  static final String KEY_COMMIT = "commit";

  private static final Logger logger = Logger.getLogger(BuildInfo.class.getName());
  private static final Metadata CURRENT = loadFromClasspath();

  /// Parsed build metadata carrier.
  record Metadata(String version, String commit) {
    String displayVersion() {
      return commit.isEmpty() ? version : version + " (" + commit + ")";
    }
  }

  private BuildInfo() {}

  /// Returns the build version string, falling back to `"dev"` when metadata is unavailable.
  public static String version() {
    return CURRENT.version();
  }

  /// Returns the short source commit identifier, or an empty string if unavailable.
  public static String commit() {
    return CURRENT.commit();
  }

  /// Returns the human-readable version string including the short commit identifier when present.
  public static String displayVersion() {
    return CURRENT.displayVersion();
  }

  static Metadata parse(Properties props) {
    String rawVersion = props.getProperty(KEY_VERSION, "");
    String rawCommit = props.getProperty(KEY_COMMIT, "");
    String trimmedVersion = rawVersion.trim();
    String trimmedCommit = rawCommit.trim();
    return new Metadata(trimmedVersion.isEmpty() ? DEFAULT_VERSION : trimmedVersion, trimmedCommit);
  }

  static Metadata load(@Nullable InputStream in) {
    if (in == null) {
      return new Metadata(DEFAULT_VERSION, "");
    }
    Properties props = new Properties();
    try {
      props.load(in);
      return parse(props);
    } catch (IOException e) {
      logger.log(Level.WARNING, "Failed to read build metadata resource " + RESOURCE_NAME, e);
      return new Metadata(DEFAULT_VERSION, "");
    }
  }

  private static Metadata loadFromClasspath() {
    try (InputStream in = BuildInfo.class.getResourceAsStream(RESOURCE_NAME)) {
      return load(in);
    } catch (IOException e) {
      logger.log(Level.WARNING, "Failed to close build metadata resource " + RESOURCE_NAME, e);
      return new Metadata(DEFAULT_VERSION, "");
    }
  }
}
