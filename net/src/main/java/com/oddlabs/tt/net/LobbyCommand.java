package com.oddlabs.tt.net;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.player.SlotType;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Sealed hierarchy of pre-game lobby commands sent from a client to the lobby server.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
sealed interface LobbyCommand
    permits LobbyCommand.ResetSlotState, LobbyCommand.SetPlayerSlot, LobbyCommand.StartServer, LobbyCommand.Chat {

  @Serdeable
  @JsonTypeName("ResetSlotState")
  record ResetSlotState(int slot, boolean open) implements LobbyCommand {}

  @Serdeable
  @JsonTypeName("SetPlayerSlot")
  record SetPlayerSlot(int slot, SlotType slotType, Tribe tribe, int team, boolean ready, AIDifficulty aiDifficulty)
      implements LobbyCommand {
    public SetPlayerSlot {
      Objects.requireNonNull(slotType, "slotType");
      Objects.requireNonNull(tribe, "tribe");
      Objects.requireNonNull(aiDifficulty, "aiDifficulty");
    }
  }

  @Serdeable
  @JsonTypeName("StartServer")
  record StartServer() implements LobbyCommand {}

  @Serdeable
  @JsonTypeName("Chat")
  record Chat(String text) implements LobbyCommand {
    public Chat {
      Objects.requireNonNull(text, "text");
    }
  }
}
