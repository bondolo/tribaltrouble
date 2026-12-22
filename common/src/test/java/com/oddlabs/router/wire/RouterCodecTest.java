package com.oddlabs.router.wire;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.oddlabs.net.MessageCodecContractTest;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.net.WireFormat;
import com.oddlabs.router.SessionID;
import com.oddlabs.router.SessionInfo;
import com.oddlabs.util.ByteBufferOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
final class RouterCodecTest {
  private static final SerdeMessageCodec<RouterPacket> PACKET_CODEC = new SerdeMessageCodec<>(RouterPacket.class);
  private static final SerdeMessageCodec<RouterEvent> EVENT_CODEC = new SerdeMessageCodec<>(RouterEvent.class);
  private static final SerdeMessageCodec<SerdePayload> PAYLOAD_CODEC = new SerdeMessageCodec<>(SerdePayload.class);

  private static SerdePayload serdePayload(String json) {
    try {
      return PAYLOAD_CODEC.decode(ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8)));
    } catch (IOException e) {
      throw new AssertionError("Failed to construct test SerdePayload from: " + json, e);
    }
  }

  @Nested
  final class RouterPacketContractTest extends MessageCodecContractTest<RouterPacket> {
    @Override
    protected Class<RouterPacket> messageType() {
      return RouterPacket.class;
    }

    @Override
    protected List<RouterPacket> sampleMessages() {
      SerdePayload commandPayload = serdePayload("{\"type\":\"ExitTower\",\"buildingId\":12}");
      SerdePayload chatPayload = serdePayload("{\"type\":\"Chat\",\"text\":\"hello\",\"team\":false}");
      SerdePayload beaconPayload = serdePayload("{\"type\":\"Beacon\",\"x\":10.5,\"y\":20.25}");
      return List.of(
          new RouterPacket.Login(new SessionID(981273L), new SessionInfo(2, 60), 0),
          new RouterPacket.Login(RouterPacket.PROTOCOL_VERSION, new SessionID(0L), new SessionInfo(8, 120), 7),
          new RouterPacket.RelayGameStatePayload(commandPayload),
          new RouterPacket.RelayBroadcastPayload(chatPayload),
          new RouterPacket.RelayTargetPayload(1, beaconPayload),
          new RouterPacket.Checksum(0x12345678),
          new RouterPacket.Checksum(0),
          new RouterPacket.Checksum(-1));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"Login\",\"sessionId\":{\"id\":1}}",
          "{\"type\":\"RelayGameStatePayload\"}",
          "{\"type\":\"RelayGameStatePayload\",\"payload\":null}");
    }
  }

  @Nested
  final class RouterEventContractTest extends MessageCodecContractTest<RouterEvent> {
    @Override
    protected Class<RouterEvent> messageType() {
      return RouterEvent.class;
    }

    @Override
    protected List<RouterEvent> sampleMessages() {
      SerdePayload commandPayload = serdePayload("{\"type\":\"ExitTower\",\"buildingId\":12}");
      SerdePayload beaconPayload = serdePayload("{\"type\":\"Beacon\",\"x\":1.0,\"y\":2.0}");
      return List.of(
          new RouterEvent.Start(),
          new RouterEvent.Heartbeat(0),
          new RouterEvent.Heartbeat(1260),
          new RouterEvent.ReceiveGameStatePayload(0, 1320, commandPayload),
          new RouterEvent.ReceivePeerPayload(1, beaconPayload),
          new RouterEvent.PlayerDisconnected(0, false),
          new RouterEvent.PlayerDisconnected(1, true),
          new RouterEvent.UnsupportedProtocolVersion(RouterPacket.PROTOCOL_VERSION, 99),
          new RouterEvent.UnsupportedProtocolVersion(1, 0));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"ReceiveGameStatePayload\",\"clientId\":0,\"millis\":100}",
          "{\"type\":\"ReceiveGameStatePayload\",\"clientId\":0,\"millis\":100,\"payload\":null}",
          "{\"type\":\"ReceivePeerPayload\",\"clientId\":1,\"payload\":null}");
    }
  }

  @Test
  void serdePayloadsSerializeInlineInJsonWithoutEscapingOrWrapperObject() throws IOException {
    SerdePayload commandPayload = serdePayload("{\"type\":\"ExitTower\",\"buildingId\":12}");
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);

    PACKET_CODEC.encode(new RouterPacket.RelayGameStatePayload(commandPayload), out);
    String packetJson = new String(out.toByteArray(), StandardCharsets.UTF_8);
    assertFalse(packetJson.contains("\\\""), "Payload should be nested JSON, not escaped string: " + packetJson);
    assertFalse(packetJson.contains("\"node\""), "SerdePayload must serialize inline without wrapper: " + packetJson);

    out.reset();
    EVENT_CODEC.encode(new RouterEvent.ReceiveGameStatePayload(0, 1320, commandPayload), out);
    String eventJson = new String(out.toByteArray(), StandardCharsets.UTF_8);
    assertFalse(eventJson.contains("\\\""), "Payload should be nested JSON, not escaped string: " + eventJson);
    assertFalse(eventJson.contains("\"node\""), "SerdePayload must serialize inline without wrapper: " + eventJson);
  }
}
