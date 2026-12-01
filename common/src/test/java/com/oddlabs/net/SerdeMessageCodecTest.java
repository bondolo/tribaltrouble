package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.util.ByteBufferOutputStream;
import io.micronaut.serde.annotation.Serdeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/// Unit tests for [SerdeMessageCodec], [SerdePayload], and [EncodedMessage].
final class SerdeMessageCodecTest {

  @Serdeable
  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  sealed interface TestEnvelope permits TestEnvelope.Ping, TestEnvelope.Inner, TestEnvelope.Nested {

    @Serdeable
    @JsonTypeName("Ping")
    record Ping(int seq) implements TestEnvelope {}

    @Serdeable
    @JsonTypeName("Inner")
    record Inner(String text, int value) implements TestEnvelope {
      public Inner {
        if (value < 0) {
          throw new IllegalArgumentException("value must be non-negative");
        }
      }
    }

    @Serdeable
    @JsonTypeName("Nested")
    record Nested(String label, SerdePayload payload) implements TestEnvelope {}
  }

  private static final SerdeMessageCodec<TestEnvelope> CODEC = new SerdeMessageCodec<>(TestEnvelope.class);

  @Test
  void encodeAndDecodeRoundTripHeapAndDirectBuffers() throws IOException {
    TestEnvelope.Inner original = new TestEnvelope.Inner("hello", 42);
    ByteBufferOutputStream out = new ByteBufferOutputStream(64, false);
    CODEC.encode(original, out);
    byte[] bytes = out.toByteArray();

    // Heap buffer slice with non-zero initial position
    ByteBuffer heap = ByteBuffer.allocate(bytes.length + 8);
    heap.position(4);
    heap.put(bytes);
    heap.limit(4 + bytes.length);
    heap.position(4);
    assertEquals(original, CODEC.decode(heap));

    // Direct buffer
    ByteBuffer direct = ByteBuffer.allocateDirect(bytes.length);
    direct.put(bytes);
    direct.flip();
    assertEquals(original, CODEC.decode(direct));
  }

  @Test
  void encodeMessageProducesValidEncodedFrameBytes() throws IOException {
    TestEnvelope.Ping ping = new TestEnvelope.Ping(99);
    EncodedMessage<TestEnvelope> encoded = CODEC.encodeMessage(ping);
    TestEnvelope decoded = CODEC.decode(ByteBuffer.wrap(encoded.bytes()));
    assertEquals(ping, decoded);
  }

  @Test
  void serdePayloadRoundTripsInlineWithoutStringEscaping() throws IOException {
    TestEnvelope.Inner inner = new TestEnvelope.Inner("nested-value", 7);
    SerdePayload payload1 = CODEC.encodePayload(inner);
    SerdePayload payload2 = CODEC.encodePayload(inner);
    assertEquals(payload1, payload2);
    assertEquals(payload1.hashCode(), payload2.hashCode());
    assertFalse(payload1.toString().isEmpty());

    TestEnvelope.Nested envelope = new TestEnvelope.Nested("wrapper", payload1);
    EncodedMessage<TestEnvelope> encoded = CODEC.encodeMessage(envelope);
    String json = new String(encoded.bytes(), StandardCharsets.UTF_8);
    assertTrue(json.contains("\"payload\":{"), "Expected inline JSON payload object, got: " + json);
    assertTrue(json.contains("\"type\":\"Inner\""), "Expected Inner discriminator, got: " + json);
    assertFalse(json.contains("\\\"type\\\""), "Unexpected escaped JSON string in payload: " + json);

    TestEnvelope decoded = CODEC.decode(ByteBuffer.wrap(encoded.bytes()));
    assertEquals(envelope, decoded);
    TestEnvelope.Nested decodedNested = (TestEnvelope.Nested) decoded;
    assertEquals(inner, CODEC.decodePayload(decodedNested.payload()));
  }

  @Test
  @SuppressWarnings("NullAway")
  void decodeRejectsMalformedNullAndInvalidPayloadsWithIOException() throws IOException {
    assertThrows(IOException.class, () -> CODEC.decode(ByteBuffer.wrap("{bad".getBytes(StandardCharsets.UTF_8))));
    assertThrows(IOException.class, () -> CODEC.decode(ByteBuffer.wrap("null".getBytes(StandardCharsets.UTF_8))));
    assertThrows(
        IOException.class,
        () -> CODEC.decode(ByteBuffer.wrap("{\"type\":\"Unknown\"}".getBytes(StandardCharsets.UTF_8))));
    assertThrows(
        IOException.class,
        () ->
            CODEC.decode(
                ByteBuffer.wrap("{\"type\":\"Inner\",\"text\":null,\"value\":1}".getBytes(StandardCharsets.UTF_8))));
    assertThrows(
        IOException.class,
        () ->
            CODEC.decode(
                ByteBuffer.wrap("{\"type\":\"Inner\",\"text\":\"ok\",\"value\":-1}".getBytes(StandardCharsets.UTF_8))));
    assertThrows(NullPointerException.class, () -> CODEC.decode(null));
    assertThrows(NullPointerException.class, () -> CODEC.decodePayload(null));

    SerdeMessageCodec<TestEnvelope.Inner> innerCodec = new SerdeMessageCodec<>(TestEnvelope.Inner.class);
    SerdePayload pingPayload = CODEC.encodePayload(new TestEnvelope.Ping(5));
    assertThrows(IOException.class, () -> innerCodec.decodePayload(pingPayload));
  }

  @Test
  void wireFormatValidatesRangesAndDefaultEncodeMessageWorks() throws IOException {
    assertEquals(WireFormat.JSON_V1, CODEC.format());

    assertThrows(IllegalArgumentException.class, () -> new WireFormat(-1, 1));
    assertThrows(IllegalArgumentException.class, () -> new WireFormat(256, 1));
    assertThrows(IllegalArgumentException.class, () -> new WireFormat(1, -1));
    assertThrows(IllegalArgumentException.class, () -> new WireFormat(1, 65_536));

    MessageCodec<String> customCodec =
        new MessageCodec<>() {
          @Override
          public WireFormat format() {
            return new WireFormat(42, 7);
          }

          @Override
          public void encode(String message, OutputStream out) throws IOException {
            out.write(message.getBytes(StandardCharsets.UTF_8));
          }

          @Override
          public String decode(ByteBuffer in) {
            byte[] bytes = new byte[in.remaining()];
            in.get(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
          }
        };

    EncodedMessage<String> encoded = customCodec.encodeMessage("wire-check");
    assertEquals("wire-check", customCodec.decode(ByteBuffer.wrap(encoded.bytes())));
  }

  @Test
  void toPayloadConvertsValidEncodedMessageAndRejectsMalformedBytes() throws IOException {
    TestEnvelope.Inner original = new TestEnvelope.Inner("direct-bytes", 19);
    EncodedMessage<TestEnvelope> encoded = CODEC.encodeMessage(original);

    SerdePayload fromEncoded = CODEC.toPayload(encoded);
    assertEquals(CODEC.encodePayload(original), fromEncoded);
    assertEquals(original, CODEC.decodePayload(fromEncoded));

    EncodedMessage<TestEnvelope> malformed = new EncodedMessage<>("{bad".getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> CODEC.toPayload(malformed));
  }
}
