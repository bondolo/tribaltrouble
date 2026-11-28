package com.oddlabs.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/// Unit tests for [ByteBufferOutputStream] capacity validation, growth, and reset behavior.
final class ByteBufferOutputStreamTest {

  @Test
  void rejectsNonPositiveInitialCapacity() {
    assertThrows(IllegalArgumentException.class, () -> new ByteBufferOutputStream(0, false));
    assertThrows(IllegalArgumentException.class, () -> new ByteBufferOutputStream(-1, false));
    assertThrows(IllegalArgumentException.class, () -> new ByteBufferOutputStream(0, true));
    assertThrows(IllegalArgumentException.class, () -> new ByteBufferOutputStream(-8, true));
  }

  @Test
  void growsDynamicallyAndResetsForHeapAndDirectBuffers() {
    byte[] first = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    byte[] second = "reset-ok".getBytes(StandardCharsets.UTF_8);

    ByteBufferOutputStream heap = new ByteBufferOutputStream(8, false);
    assertFalse(heap.buffer().isDirect());
    heap.write('!');
    heap.write(first, 0, first.length);
    byte[] expectedFirst = new byte[1 + first.length];
    expectedFirst[0] = '!';
    System.arraycopy(first, 0, expectedFirst, 1, first.length);
    assertArrayEquals(expectedFirst, heap.toByteArray());
    assertFalse(heap.buffer().isDirect());

    heap.reset();
    heap.write(second, 0, second.length);
    assertArrayEquals(second, heap.toByteArray());

    ByteBufferOutputStream direct = new ByteBufferOutputStream(8, true);
    assertTrue(direct.buffer().isDirect());
    direct.write('!');
    direct.write(first, 0, first.length);
    assertArrayEquals(expectedFirst, direct.toByteArray());
    assertTrue(direct.buffer().isDirect());

    direct.reset();
    direct.write(second, 0, second.length);
    assertArrayEquals(second, direct.toByteArray());
  }
}
