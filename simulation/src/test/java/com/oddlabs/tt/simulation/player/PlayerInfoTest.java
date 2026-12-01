package com.oddlabs.tt.simulation.player;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.tt.base.model.Tribe;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;

/// Unit tests verifying PlayerInfo serialization and state contracts.
final class PlayerInfoTest {

  @Test
  void testSerializationRoundTrip() throws Exception {
    PlayerInfo original = new PlayerInfo(1, Tribe.VIKINGS, "Olaf");
    assertEquals(Tribe.VIKINGS, original.tribe());
    assertEquals(1, original.team());
    assertEquals("Olaf", original.name());

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
      oos.writeObject(original);
    }

    PlayerInfo deserialized;
    try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
      deserialized = (PlayerInfo) ois.readObject();
    }

    assertEquals(original, deserialized);
    assertEquals(Tribe.VIKINGS, deserialized.tribe());
    assertEquals(1, deserialized.team());
    assertEquals("Olaf", deserialized.name());
  }

  @Test
  void testNativesSerializationRoundTrip() throws Exception {
    PlayerInfo original = new PlayerInfo(0, Tribe.NATIVES, "Maku");
    assertEquals(Tribe.NATIVES, original.tribe());

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
      oos.writeObject(original);
    }

    PlayerInfo deserialized;
    try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
      deserialized = (PlayerInfo) ois.readObject();
    }

    assertEquals(original, deserialized);
    assertEquals(Tribe.NATIVES, deserialized.tribe());
    assertEquals(0, deserialized.team());
    assertEquals("Maku", deserialized.name());
  }
}
