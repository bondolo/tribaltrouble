package com.oddlabs.tt.net;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.SlotType;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Wire snapshot of a pre-game lobby slot's configuration and occupancy.
@Serdeable
record LobbyPlayerSlot(
    int slot,
    SlotType type,
    int rating,
    boolean ready,
    @Nullable PlayerInfo playerInfo,
    @Nullable Integer hostId,
    AIDifficulty aiDifficulty) {
  public LobbyPlayerSlot {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(aiDifficulty, "aiDifficulty");
  }

  static LobbyPlayerSlot fromPlayerSlot(PlayerSlot playerSlot) {
    return new LobbyPlayerSlot(
        playerSlot.getSlot(),
        playerSlot.getType(),
        playerSlot.getRating(),
        playerSlot.isReady(),
        playerSlot.getInfo(),
        playerSlot.getHostId(),
        playerSlot.getAIDifficulty());
  }

  PlayerSlot toPlayerSlot() {
    PlayerSlot playerSlot = new PlayerSlot(slot);
    playerSlot.setType(type);
    playerSlot.setRating(rating);
    playerSlot.setReady(ready);
    playerSlot.setInfo(playerInfo);
    playerSlot.setHostId(hostId);
    playerSlot.setAIDifficulty(aiDifficulty);
    return playerSlot;
  }
}
