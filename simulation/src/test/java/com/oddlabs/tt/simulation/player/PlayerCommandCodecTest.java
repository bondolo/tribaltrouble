package com.oddlabs.tt.simulation.player;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.oddlabs.net.MessageCodecContractTest;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.WireFormat;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.model.Action;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.DeployType;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

final class PlayerCommandCodecTest extends MessageCodecContractTest<PlayerCommand> {
  private static final SerdeMessageCodec<PlayerCommand> JSON_CODEC = new SerdeMessageCodec<>(PlayerCommand.class);

  @Override
  protected Class<PlayerCommand> messageType() {
    return PlayerCommand.class;
  }

  @Override
  protected List<PlayerCommand> sampleMessages() {
    return List.of(
        new PlayerCommand.DeployUnits(14, DeployType.ROCK_WARRIOR, 5),
        new PlayerCommand.DeployUnits(14, DeployType.IRON_WARRIOR, 0),
        new PlayerCommand.DeployUnits(14, DeployType.RUBBER_WARRIOR, -1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON, 20),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_HARVEST_TREE, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_TRANSPORT_TREE, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_HARVEST_ROCK, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_TRANSPORT_ROCK, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_HARVEST_IRON, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_TRANSPORT_IRON, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_HARVEST_RUBBER, 1),
        new PlayerCommand.DeployUnits(14, DeployType.PEON_TRANSPORT_RUBBER, 1),
        new PlayerCommand.BuildWeapons(14, WeaponTier.ROCK, 1, false),
        new PlayerCommand.BuildWeapons(14, WeaponTier.IRON, 1_000_000, true),
        new PlayerCommand.BuildWeapons(14, WeaponTier.RUBBER, 0, true),
        new PlayerCommand.DoMagic(19, MagicType.POISON_FOG, false),
        new PlayerCommand.DoMagic(19, MagicType.LIGHTNING_CLOUD, true),
        new PlayerCommand.DoMagic(19, MagicType.STUN, false),
        new PlayerCommand.DoMagic(19, MagicType.SONIC_BLAST, true),
        new PlayerCommand.ExitTower(22),
        new PlayerCommand.TrainChieftain(7, true),
        new PlayerCommand.TrainChieftain(7, false),
        new PlayerCommand.PlaceBuilding(List.of(), BuildingType.QUARTERS, 0, 0),
        new PlayerCommand.PlaceBuilding(List.of(21, 22, 23), BuildingType.ARMORY, 48, 52),
        new PlayerCommand.PlaceBuilding(List.of(21), BuildingType.TOWER, 99, 101),
        new PlayerCommand.SetRallyPointTarget(7, 99),
        new PlayerCommand.SetRallyPointCoords(7, 15, 25),
        new PlayerCommand.SetTarget(List.of(), 88, Action.DEFAULT, false),
        new PlayerCommand.SetTarget(List.of(31, 32), 88, Action.MOVE, true),
        new PlayerCommand.SetTarget(List.of(31, 32), 88, Action.ATTACK, true),
        new PlayerCommand.SetTarget(List.of(31), 88, Action.GATHER_REPAIR, false),
        new PlayerCommand.SetTarget(List.of(31), 88, Action.DEFEND, true),
        new PlayerCommand.SetLandscapeTarget(List.of(), 0, 0, Action.DEFAULT, false),
        new PlayerCommand.SetLandscapeTarget(List.of(31, 32), 64, 70, Action.MOVE, false),
        new PlayerCommand.SetLandscapeTarget(List.of(31), 64, 70, Action.ATTACK, true),
        new PlayerCommand.SetLandscapeTarget(List.of(31), 64, 70, Action.GATHER_REPAIR, false),
        new PlayerCommand.SetLandscapeTarget(List.of(31), 64, 70, Action.DEFEND, true),
        new PlayerCommand.SetPreferredGamespeed(GameSpeed.PAUSE),
        new PlayerCommand.SetPreferredGamespeed(GameSpeed.NORMAL),
        new PlayerCommand.SetPreferredGamespeed(null),
        new PlayerCommand.ChangePreferredGamespeed(1),
        new PlayerCommand.ChangePreferredGamespeed(-1));
  }

  @Override
  protected List<byte[]> invalidPayloads(WireFormat format) {
    if (!format.equals(WireFormat.JSON_V1)) {
      return List.of();
    }
    return utf8Payloads(
        "null",
        "{\"type\":\"Unknown\"}",
        "{\"type\":\"DeployUnits\",\"buildingId\":1,\"numUnits\":2}",
        "{\"type\":\"PlaceBuilding\",\"selectionIds\":[1],\"gridX\":10,\"gridY\":10}",
        "{\"type\":\"PlaceBuilding\",\"selectionIds\":null,\"templateType\":\"TOWER\",\"gridX\":10,\"gridY\":10}",
        "{\"type\":\"SetTarget\",\"selectionIds\":[1],\"targetEntityId\":2,\"aggressive\":true}",
        "{\"type\":\"SetLandscapeTarget\",\"selectionIds\":null,\"gridX\":1,\"gridY\":1,\"action\":\"MOVE\"}");
  }

  @Test
  void doMagicDefaultsClearStackToTrueWhenOmitted() throws IOException {
    ByteBuffer buf =
        ByteBuffer.wrap(
            "{\"type\":\"DoMagic\",\"chieftainId\":19,\"magic\":\"LIGHTNING_CLOUD\"}".getBytes(StandardCharsets.UTF_8));
    PlayerCommand decoded = JSON_CODEC.decode(buf);
    assertEquals(new PlayerCommand.DoMagic(19, MagicType.LIGHTNING_CLOUD, true), decoded);
  }
}
