package com.oddlabs.tt.simulation.model.manifest;

import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/// Shared immutable collection, ratio evaluation, and validation helpers for simulation manifests and codecs.
public final class ManifestValidation {
  private static final int RATIO_LENGTH = 2;

  private ManifestValidation() {}

  /// Returns an unmodifiable `EnumMap`-backed copy of `source`, or `Map.of()` when empty.
  public static <K extends Enum<K>, V> Map<K, V> immutableEnumMap(Class<K> keyType, Map<K, V> source) {
    if (source.isEmpty()) {
      return Map.of();
    }
    EnumMap<K, V> copy = new EnumMap<>(keyType);
    copy.putAll(source);
    return Collections.unmodifiableMap(copy);
  }

  /// Evaluates a `[numerator, denominator]` ratio in IEEE-754 binary32 precision.
  public static float evaluateRatio(List<Integer> ratio) {
    return (float) ratio.get(0) / (float) ratio.get(1);
  }

  static void validatePositiveInt(int value, String fieldName, String prefix) throws IOException {
    if (value <= 0) {
      throw new IOException(prefix + fieldName + " must be > 0, got " + value);
    }
  }

  static void validatePositiveFinite(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value <= 0f) {
      throw new IOException(prefix + fieldName + " must be finite and > 0, got " + value);
    }
  }

  static void validateNonNegativeFinite(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value < 0f) {
      throw new IOException(prefix + fieldName + " must be finite and >= 0, got " + value);
    }
  }

  static void validateProbabilityInclusive(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value < 0f || value > 1f) {
      throw new IOException(prefix + fieldName + " must be finite and in [0, 1], got " + value);
    }
  }

  static void validateProbabilityPositive(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value <= 0f || value > 1f) {
      throw new IOException(prefix + fieldName + " must be finite and in (0, 1], got " + value);
    }
  }

  static void validateRatio(List<Integer> ratio, String fieldName, String prefix) throws IOException {
    if (ratio.size() != RATIO_LENGTH) {
      throw new IOException(prefix + fieldName + " must have length " + RATIO_LENGTH + ", got " + ratio.size());
    }
    int numerator = ratio.get(0);
    int denominator = ratio.get(1);
    if (numerator < 0 || denominator <= 0 || numerator > denominator) {
      throw new IOException(
          prefix
              + fieldName
              + " must satisfy 0 <= num <= den and den > 0, got ["
              + numerator
              + ", "
              + denominator
              + "]");
    }
  }

  static void validatePositiveRatio(List<Integer> ratio, String fieldName, String prefix) throws IOException {
    if (ratio.size() != RATIO_LENGTH) {
      throw new IOException(prefix + fieldName + " must have length " + RATIO_LENGTH + ", got " + ratio.size());
    }
    int numerator = ratio.get(0);
    int denominator = ratio.get(1);
    if (numerator <= 0 || denominator <= 0) {
      throw new IOException(
          prefix + fieldName + " must satisfy num > 0 and den > 0, got [" + numerator + ", " + denominator + "]");
    }
  }

  static void validatePositiveUnitRatio(List<Integer> ratio, String fieldName, String prefix) throws IOException {
    validatePositiveRatio(ratio, fieldName, prefix);
    int numerator = ratio.get(0);
    int denominator = ratio.get(1);
    if (numerator > denominator) {
      throw new IOException(
          prefix + fieldName + " must satisfy 0 < num <= den, got [" + numerator + ", " + denominator + "]");
    }
  }
}
