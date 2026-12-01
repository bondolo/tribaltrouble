package com.oddlabs.net;

import io.micronaut.core.type.Argument;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/// Reflection-free [MessageCodec] backed by Micronaut Serde's compile-time [ObjectMapper].
public final class SerdeMessageCodec<M> implements MessageCodec<M> {
  private static final int DEFAULT_ARRAY_SIZE_THRESHOLD = 100;

  private static final SerializationConfiguration NON_NULL_SERIALIZATION =
      new SerializationConfiguration() {
        @Override
        public SerdeConfig.SerInclude getInclusion() {
          return SerdeConfig.SerInclude.NON_NULL;
        }

        @Override
        public boolean isAlwaysSerializeErrorsAsList() {
          return true;
        }
      };

  private static final DeserializationConfiguration STRICT_DESERIALIZATION =
      new DeserializationConfiguration() {
        @Override
        public boolean isIgnoreUnknown() {
          return true;
        }

        @Override
        public int getArraySizeThreshold() {
          return DEFAULT_ARRAY_SIZE_THRESHOLD;
        }

        @Override
        public boolean isStrictNullable() {
          return true;
        }
      };

  private static final ObjectMapper MAPPER =
      ObjectMapper.getDefault().cloneWithConfiguration(null, NON_NULL_SERIALIZATION, STRICT_DESERIALIZATION);

  private final Argument<M> messageType;
  private final WireFormat format;

  public SerdeMessageCodec(Class<M> messageType) {
    this(Argument.of(messageType), WireFormat.JSON_V1);
  }

  SerdeMessageCodec(Class<M> messageType, WireFormat format) {
    this(Argument.of(messageType), format);
  }

  public SerdeMessageCodec(Argument<M> messageType) {
    this(messageType, WireFormat.JSON_V1);
  }

  private SerdeMessageCodec(Argument<M> messageType, WireFormat format) {
    this.messageType = messageType;
    this.format = format;
  }

  @Override
  public WireFormat format() {
    return format;
  }

  @Override
  public void encode(M message, OutputStream out) throws IOException {
    try {
      MAPPER.writeValue(out, message);
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to encode message for " + messageType.getType().getSimpleName(), e);
    }
  }

  @Override
  public EncodedMessage<M> encodeMessage(M message) throws IOException {
    try {
      return new EncodedMessage<>(MAPPER.writeValueAsBytes(message));
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to encode message for " + messageType.getType().getSimpleName(), e);
    }
  }

  @Override
  public M decode(ByteBuffer in) throws IOException {
    try (InputStream stream = new ByteBufferInputStream(in)) {
      M decoded = MAPPER.readValue(stream, messageType);
      if (decoded == null) {
        throw new IOException("Decoded message was null for " + messageType.getType().getSimpleName());
      }
      return decoded;
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid message payload for " + messageType.getType().getSimpleName(), e);
    }
  }

  public SerdePayload encodePayload(M message) throws IOException {
    try {
      return new SerdePayload(MAPPER.writeValueToTree(message));
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to encode payload for " + messageType.getType().getSimpleName(), e);
    }
  }

  public SerdePayload toPayload(EncodedMessage<M> encoded) throws IOException {
    try {
      return new SerdePayload(MAPPER.readValue(encoded.bytes(), JsonNode.class));
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid message payload for " + messageType.getType().getSimpleName(), e);
    }
  }

  public M decodePayload(SerdePayload payload) throws IOException {
    try {
      M decoded = MAPPER.readValueFromTree(payload.node(), messageType);
      if (decoded == null) {
        throw new IOException("Decoded payload was null for " + messageType.getType().getSimpleName());
      }
      return decoded;
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid message payload for " + messageType.getType().getSimpleName(), e);
    }
  }

  private static final class ByteBufferInputStream extends InputStream {
    private final ByteBuffer buffer;

    ByteBufferInputStream(ByteBuffer buffer) {
      this.buffer = buffer;
    }

    @Override
    public int read() {
      return buffer.hasRemaining() ? (buffer.get() & 0xFF) : -1;
    }

    @Override
    public int read(byte[] b, int off, int len) {
      if (!buffer.hasRemaining()) {
        return -1;
      }
      int count = Math.min(len, buffer.remaining());
      buffer.get(b, off, count);
      return count;
    }
  }
}
