package com.oddlabs.net;

/// Type-tagged pre-encoded wire frame bytes produced by a [MessageCodec] for zero-reserialization broadcast.
// Phantom type parameter enforces message hierarchy matching between MessageCodec and MessageChannel.
@SuppressWarnings("UnusedTypeParameter")
public final class EncodedMessage<M> {
  private final byte[] bytes;

  EncodedMessage(byte[] bytes) {
    this.bytes = bytes;
  }

  byte[] bytes() {
    return bytes;
  }

  public byte[] toByteArray() {
    return bytes.clone();
  }
}
