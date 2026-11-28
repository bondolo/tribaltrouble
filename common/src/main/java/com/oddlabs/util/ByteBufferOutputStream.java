package com.oddlabs.util;

import java.io.OutputStream;
import java.nio.ByteBuffer;

/// Resizable [OutputStream] backed by a heap or direct [ByteBuffer].
public final class ByteBufferOutputStream extends OutputStream {
  private static final int BUFFER_SIZE = 16382;

  private ByteBuffer buffer;

  public ByteBufferOutputStream(boolean direct) {
    this(BUFFER_SIZE, direct);
  }

  public ByteBufferOutputStream(int initialCapacity, boolean direct) {
    super();
    if (initialCapacity <= 0) {
      throw new IllegalArgumentException("initialCapacity must be positive: " + initialCapacity);
    }
    if (direct) buffer = ByteBuffer.allocateDirect(initialCapacity);
    else buffer = ByteBuffer.allocate(initialCapacity);
  }

  public void reset() {
    buffer.clear();
  }

  public byte[] toByteArray() {
    byte[] result = new byte[buffer.position()];
    buffer.flip();
    buffer.get(result);
    return result;
  }

  public ByteBuffer buffer() {
    return buffer;
  }

  private void ensureCapacity(int size) {
    if (buffer.remaining() < size) {
      int new_capacity = buffer.capacity() * 2 + size;
      new_capacity = (new_capacity + 7) & ~7; // Pad to 8 bytes
      ByteBuffer new_buffer =
          buffer.isDirect() ? ByteBuffer.allocateDirect(new_capacity) : ByteBuffer.allocate(new_capacity);
      buffer.flip();
      new_buffer.put(buffer);
      buffer = new_buffer;
    }
  }

  @Override
  public void write(byte[] bytes, int offset, int length) {
    ensureCapacity(length);
    buffer.put(bytes, offset, length);
  }

  @Override
  public void write(int b_int) {
    ensureCapacity(1);
    byte b = (byte) (b_int & 0xff);
    buffer.put(b);
  }
}
