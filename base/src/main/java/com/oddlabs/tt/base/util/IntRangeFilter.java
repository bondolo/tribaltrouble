package com.oddlabs.tt.base.util;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Parses comma-separated integer and inclusive range expressions (`5`, `10-20`, `10..20`, `-20`, `10-`, `..20`,
/// `10..`) for matching tick or run numbers.
public final class IntRangeFilter {
  private static final IntRangeFilter MATCH_ALL =
      new IntRangeFilter(new Range[] {new Range(Integer.MIN_VALUE, Integer.MAX_VALUE)});

  private record Range(int min, int max) {
    boolean contains(int value) {
      return value >= min && value <= max;
    }
  }

  private final Range[] ranges;

  private IntRangeFilter(Range[] ranges) {
    this.ranges = ranges;
  }

  /// Parses `spec` into a filter, or returns `null` when `spec` is `null` or blank.
  public static @Nullable IntRangeFilter parseOrNull(@Nullable String spec) {
    if (spec == null || spec.isBlank()) {
      return null;
    }
    return parse(spec);
  }

  /// Parses `spec` into a filter, or returns a filter matching all integers when `spec` is `null` or blank.
  public static IntRangeFilter parseOrMatchAll(@Nullable String spec) {
    if (spec == null || spec.isBlank()) {
      return MATCH_ALL;
    }
    return parse(spec);
  }

  private static IntRangeFilter parse(String spec) {
    List<Range> parsed = new ArrayList<>();
    for (String rawToken : spec.split(",", -1)) {
      String token = rawToken.trim();
      if (token.isEmpty()) {
        continue;
      }
      parsed.add(parseToken(token));
    }
    if (parsed.isEmpty()) {
      throw new IllegalArgumentException("Invalid empty range filter spec: '" + spec + "'");
    }
    return new IntRangeFilter(parsed.toArray(Range[]::new));
  }

  private static Range parseToken(String token) {
    if (token.contains("..")) {
      return parseRange(token, "\\.\\.");
    }
    if (token.contains("-")) {
      return parseRange(token, "-");
    }
    int exact = parseBound(token, token);
    return new Range(exact, exact);
  }

  private static Range parseRange(String token, String delimiterRegex) {
    String[] parts = token.split(delimiterRegex, -1);
    if (parts.length != 2) {
      throw new IllegalArgumentException("Invalid range filter token: '" + token + "'");
    }
    String startStr = parts[0].trim();
    String endStr = parts[1].trim();
    if (startStr.isEmpty() && endStr.isEmpty()) {
      throw new IllegalArgumentException("Invalid empty range filter token: '" + token + "'");
    }
    int min = startStr.isEmpty() ? Integer.MIN_VALUE : parseBound(startStr, token);
    int max = endStr.isEmpty() ? Integer.MAX_VALUE : parseBound(endStr, token);
    if (min > max) {
      throw new IllegalArgumentException("Invalid range filter (min > max): '" + token + "'");
    }
    return new Range(min, max);
  }

  private static int parseBound(String value, String fullToken) {
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Invalid integer in range filter token: '" + fullToken + "'", e);
    }
  }

  /// Returns `true` if `value` falls within any parsed range.
  public boolean matches(int value) {
    for (Range range : ranges) {
      if (range.contains(value)) {
        return true;
      }
    }
    return false;
  }
}
