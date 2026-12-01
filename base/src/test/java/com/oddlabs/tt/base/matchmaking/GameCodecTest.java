package com.oddlabs.tt.base.matchmaking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/// Unit tests for [Game] Serde JSON serialization and constructor validation.
final class GameCodecTest {
  private static final SerdeMessageCodec<Game> CODEC = new SerdeMessageCodec<>(Game.class);

  @Test
  void roundTripsGameAndSerializesDomainEnumsByName() throws IOException {
    Game original =
        new Game(
            "Skirmish ⚔",
            MapSize.LARGE,
            Terrain.VIKING,
            (byte) 3,
            (byte) 7,
            (byte) 9,
            true,
            GameSpeed.FAST,
            "MAP-99",
            0.75f,
            250);

    EncodedMessage<Game> encoded = CODEC.encodeMessage(original);
    byte[] bytes = encoded.toByteArray();
    String json = new String(bytes, StandardCharsets.UTF_8);

    assertTrue(json.contains("\"size\":\"LARGE\""), json);
    assertTrue(json.contains("\"terrainType\":\"VIKING\""), json);
    assertTrue(json.contains("\"gamespeed\":\"FAST\""), json);

    Game decoded = CODEC.decode(ByteBuffer.wrap(bytes));
    assertEquals(original, decoded);
    assertEquals(original.hashCode(), decoded.hashCode());
  }

  @Test
  void constructorRejectsInvalidNameLengths() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new Game(
                "A", MapSize.SMALL, Terrain.NATIVE, (byte) 0, (byte) 0, (byte) 0, false, GameSpeed.NORMAL, "", 0f, 50));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new Game(
                "X".repeat(Game.MAX_LENGTH + 1),
                MapSize.SMALL,
                Terrain.NATIVE,
                (byte) 0,
                (byte) 0,
                (byte) 0,
                false,
                GameSpeed.NORMAL,
                "",
                0f,
                50));
  }
}
