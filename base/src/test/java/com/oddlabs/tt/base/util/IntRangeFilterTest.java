package com.oddlabs.tt.base.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Tests parsing, matching, and validation for [IntRangeFilter].
@NullMarked
final class IntRangeFilterTest {

  @Test
  void parseOrNullReturnsNullForNullOrBlank() {
    assertNull(IntRangeFilter.parseOrNull(null));
    assertNull(IntRangeFilter.parseOrNull(""));
    assertNull(IntRangeFilter.parseOrNull("   \t "));
  }

  @Test
  void parseOrMatchAllMatchesAllIntegersForNullOrBlank() {
    IntRangeFilter fromNull = IntRangeFilter.parseOrMatchAll(null);
    IntRangeFilter fromBlank = IntRangeFilter.parseOrMatchAll("   ");
    assertTrue(fromNull.matches(Integer.MIN_VALUE));
    assertTrue(fromNull.matches(0));
    assertTrue(fromNull.matches(Integer.MAX_VALUE));
    assertTrue(fromBlank.matches(Integer.MIN_VALUE));
    assertTrue(fromBlank.matches(42));
    assertTrue(fromBlank.matches(Integer.MAX_VALUE));
  }

  @Test
  void matchesExactValuesDashAndDotDotRangesAndOpenBounds() {
    IntRangeFilter filter = IntRangeFilter.parseOrMatchAll(" -2 , 5 , 8-9 , 12..13 , 20- ");
    int[] expectedMatches = {Integer.MIN_VALUE, 0, 1, 2, 5, 8, 9, 12, 13, 20, 25, Integer.MAX_VALUE};
    for (int value : expectedMatches) {
      assertTrue(filter.matches(value), () -> "Expected match for " + value);
    }
    int[] expectedNonMatches = {3, 4, 6, 7, 10, 11, 14, 19};
    for (int value : expectedNonMatches) {
      assertFalse(filter.matches(value), () -> "Expected non-match for " + value);
    }

    IntRangeFilter dotOpen = IntRangeFilter.parseOrNull("..2, 5..");
    assertEquals(true, dotOpen != null && dotOpen.matches(Integer.MIN_VALUE));
    assertEquals(true, dotOpen != null && dotOpen.matches(2));
    assertEquals(false, dotOpen != null && dotOpen.matches(3));
    assertEquals(false, dotOpen != null && dotOpen.matches(4));
    assertEquals(true, dotOpen != null && dotOpen.matches(5));
    assertEquals(true, dotOpen != null && dotOpen.matches(Integer.MAX_VALUE));
  }

  @Test
  void rejectsInvalidSpecs() {
    String[] invalidSpecs = {"abc", "10-5", "10..5", "-", "..", "1-2-3", "1..2..3", ",", ", ,"};
    for (String spec : invalidSpecs) {
      assertThrows(
          IllegalArgumentException.class,
          () -> IntRangeFilter.parseOrNull(spec),
          () -> "Expected parseOrNull to reject '" + spec + "'");
      assertThrows(
          IllegalArgumentException.class,
          () -> IntRangeFilter.parseOrMatchAll(spec),
          () -> "Expected parseOrMatchAll to reject '" + spec + "'");
    }
  }
}
