package com.oddlabs.tt.simulation.player;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.tt.base.model.Tribe;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

/// Unit tests verifying PlayerInfo Serde round trips and state contracts.
final class PlayerInfoTest {
  private static final SerdeMessageCodec<PlayerInfo> CODEC = new SerdeMessageCodec<>(PlayerInfo.class);

  @Test
  void testVikingSerdeRoundTrip() throws IOException {
    PlayerInfo original = new PlayerInfo(1, Tribe.VIKINGS, "Olaf");
    assertEquals(Tribe.VIKINGS, original.tribe());
    assertEquals(1, original.team());
    assertEquals("Olaf", original.name());

    var encoded = CODEC.encodeMessage(original);
    PlayerInfo deserialized = CODEC.decode(ByteBuffer.wrap(encoded.toByteArray()));

    assertEquals(original, deserialized);
    assertEquals(Tribe.VIKINGS, deserialized.tribe());
    assertEquals(1, deserialized.team());
    assertEquals("Olaf", deserialized.name());
  }

  @Test
  void testNativeSerdeRoundTrip() throws IOException {
    PlayerInfo original = new PlayerInfo(0, Tribe.NATIVES, "Maku");
    assertEquals(Tribe.NATIVES, original.tribe());

    var encoded = CODEC.encodeMessage(original);
    PlayerInfo deserialized = CODEC.decode(ByteBuffer.wrap(encoded.toByteArray()));

    assertEquals(original, deserialized);
    assertEquals(Tribe.NATIVES, deserialized.tribe());
    assertEquals(0, deserialized.team());
    assertEquals("Maku", deserialized.name());
  }
}
