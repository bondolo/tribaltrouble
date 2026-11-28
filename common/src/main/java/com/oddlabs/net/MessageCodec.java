package com.oddlabs.net;

import com.oddlabs.util.ByteBufferOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/// Stateless wire codec for encoding and decoding a protocol message hierarchy.
public interface MessageCodec<M> {
  WireFormat format();

  void encode(M message, OutputStream out) throws IOException;

  default EncodedMessage<M> encodeMessage(M message) throws IOException {
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);
    encode(message, out);
    return new EncodedMessage<>(out.toByteArray());
  }

  M decode(ByteBuffer in) throws IOException;
}
