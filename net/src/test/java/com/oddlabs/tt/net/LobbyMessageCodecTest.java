package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.oddlabs.net.MessageCodecContractTest;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.WireFormat;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import com.oddlabs.util.ByteBufferOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

final class LobbyMessageCodecTest {
  private static final SerdeMessageCodec<LobbyEvent> EVENT_CODEC = new SerdeMessageCodec<>(LobbyEvent.class);

  private static Game sampleGame() {
    return new Game(
        "Test Match",
        MapSize.MEDIUM,
        Terrain.NATIVE,
        (byte) 5,
        (byte) 6,
        (byte) 7,
        true,
        GameSpeed.NORMAL,
        "MAPCODE-42",
        0.25f,
        250);
  }

  private static IslandConfig sampleIslandConfig() {
    return new IslandConfig(Terrain.VIKING, 512, 0.5f, 0.75f, 0.25f, 42);
  }

  @Nested
  final class LobbyCommandContractTest extends MessageCodecContractTest<LobbyCommand> {
    @Override
    protected Class<LobbyCommand> messageType() {
      return LobbyCommand.class;
    }

    @Override
    protected List<LobbyCommand> sampleMessages() {
      return List.of(
          new LobbyCommand.ResetSlotState(0, true),
          new LobbyCommand.ResetSlotState(5, false),
          new LobbyCommand.SetPlayerSlot(0, SlotType.HUMAN, Tribe.NATIVES, 0, false, AIDifficulty.NONE),
          new LobbyCommand.SetPlayerSlot(5, SlotType.AI, Tribe.VIKINGS, 5, true, AIDifficulty.HARD),
          new LobbyCommand.StartServer(),
          new LobbyCommand.Chat(""),
          new LobbyCommand.Chat("Skål ⚔ hello"));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"Chat\"}",
          "{\"type\":\"Chat\",\"text\":null}",
          "{\"type\":\"SetPlayerSlot\",\"slot\":0,\"tribe\":\"NATIVES\",\"team\":0,\"ready\":true,\"aiDifficulty\":\"NONE\"}",
          "{\"type\":\"SetPlayerSlot\",\"slot\":0,\"slotType\":\"HUMAN\",\"tribe\":\"ALIENS\",\"team\":0,\"ready\":true,\"aiDifficulty\":\"NONE\"}");
    }
  }

  @Nested
  final class LobbyEventContractTest extends MessageCodecContractTest<LobbyEvent> {
    @Override
    protected Class<LobbyEvent> messageType() {
      return LobbyEvent.class;
    }

    @Override
    protected List<LobbyEvent> sampleMessages() {
      List<LobbyPlayerSlot> slots =
          List.of(
              new LobbyPlayerSlot(
                  0, SlotType.HUMAN, 1200, true, new PlayerInfo(0, Tribe.NATIVES, "HostPlayer"), 42, AIDifficulty.NONE),
              new LobbyPlayerSlot(
                  1, SlotType.AI, 0, true, new PlayerInfo(1, Tribe.VIKINGS, "Bot1"), null, AIDifficulty.NORMAL),
              new LobbyPlayerSlot(2, SlotType.OPEN, 0, false, null, null, AIDifficulty.NONE),
              new LobbyPlayerSlot(
                  3, SlotType.CLOSED, 0, true, new PlayerInfo(0, Tribe.NATIVES, ""), null, AIDifficulty.NONE));
      return List.of(
          new LobbyEvent.SetWorldConfigAndPlayerSlot(sampleGame(), sampleIslandConfig(), (short) 0),
          new LobbyEvent.SetWorldConfigAndPlayerSlot(null, sampleIslandConfig(), (short) 5),
          new LobbyEvent.SetPlayers(List.of()),
          new LobbyEvent.SetPlayers(slots),
          new LobbyEvent.StartGame(0),
          new LobbyEvent.StartGame(-1),
          new LobbyEvent.StartGame(Integer.MAX_VALUE),
          new LobbyEvent.Chat(0, ""),
          new LobbyEvent.Chat(5, "Skål ⚔"));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"SetWorldConfigAndPlayerSlot\",\"playerSlot\":0}",
          "{\"type\":\"SetWorldConfigAndPlayerSlot\",\"islandConfig\":null,\"playerSlot\":0}",
          "{\"type\":\"SetWorldConfigAndPlayerSlot\",\"game\":{\"name\":\"X\",\"size\":1,\"terrainType\":0,\"hills\":5,\"trees\":5,\"supplies\":5,\"rated\":false,\"gamespeed\":2,\"mapcode\":\"\",\"randomStartPos\":0.0,\"maxUnitCount\":250},\"islandConfig\":{\"terrain\":\"NATIVE\",\"metersPerWorld\":256,\"hills\":0.5,\"vegetation\":0.5,\"supplies\":0.5,\"seed\":42},\"playerSlot\":0}",
          "{\"type\":\"SetPlayers\",\"players\":null}",
          "{\"type\":\"Chat\",\"playerSlot\":0,\"text\":null}");
    }
  }

  @Test
  void playerInfoNameAndLobbyPlayerSlotConversionRoundTripAccurately() throws IOException {
    PlayerSlot humanSlot = new PlayerSlot(0);
    humanSlot.setType(SlotType.HUMAN);
    humanSlot.setRating(1450);
    humanSlot.setReady(true);
    humanSlot.setInfo(new PlayerInfo(1, Tribe.VIKINGS, "VikingChief ⚔"));
    humanSlot.setHostId(99);
    humanSlot.setAIDifficulty(AIDifficulty.NONE);

    PlayerSlot openSlot = new PlayerSlot(2);
    openSlot.setType(SlotType.OPEN);

    LobbyPlayerSlot convertedHuman = LobbyPlayerSlot.fromPlayerSlot(humanSlot);
    LobbyPlayerSlot convertedOpen = LobbyPlayerSlot.fromPlayerSlot(openSlot);
    assertEquals(99, convertedHuman.hostId());
    assertNull(convertedOpen.hostId());
    assertNull(convertedOpen.playerInfo());

    LobbyEvent.SetPlayers original = new LobbyEvent.SetPlayers(List.of(convertedHuman, convertedOpen));
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);
    EVENT_CODEC.encode(original, out);
    LobbyEvent.SetPlayers decoded = (LobbyEvent.SetPlayers) EVENT_CODEC.decode(ByteBuffer.wrap(out.toByteArray()));

    assertEquals(2, decoded.players().size());
    LobbyPlayerSlot decodedHuman = decoded.players().get(0);
    assertEquals(0, decodedHuman.slot());
    assertEquals(SlotType.HUMAN, decodedHuman.type());
    assertEquals(1450, decodedHuman.rating());
    assertEquals(true, decodedHuman.ready());
    assertEquals(99, decodedHuman.hostId());
    assertEquals("VikingChief ⚔", decodedHuman.playerInfo().name());
    assertEquals(Tribe.VIKINGS, decodedHuman.playerInfo().tribe());
    assertEquals(1, decodedHuman.playerInfo().team());
    assertEquals(AIDifficulty.NONE, decodedHuman.aiDifficulty());

    PlayerSlot restoredHuman = decodedHuman.toPlayerSlot();
    assertEquals(0, restoredHuman.getSlot());
    assertEquals(SlotType.HUMAN, restoredHuman.getType());
    assertEquals(1450, restoredHuman.getRating());
    assertEquals(true, restoredHuman.isReady());
    assertEquals(99, restoredHuman.getHostId());
    assertEquals("VikingChief ⚔", restoredHuman.getInfo().name());
    assertEquals(Tribe.VIKINGS, restoredHuman.getInfo().tribe());
    assertEquals(1, restoredHuman.getInfo().team());
    assertEquals(AIDifficulty.NONE, restoredHuman.getAIDifficulty());

    PlayerSlot restoredOpen = decoded.players().get(1).toPlayerSlot();
    assertEquals(2, restoredOpen.getSlot());
    assertEquals(SlotType.OPEN, restoredOpen.getType());
    assertNull(restoredOpen.getHostId());
    assertNull(restoredOpen.getInfo());
  }
}
