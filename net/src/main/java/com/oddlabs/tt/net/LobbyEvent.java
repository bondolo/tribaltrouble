package com.oddlabs.tt.net;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Sealed hierarchy of pre-game lobby events sent from the lobby server to clients.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
sealed interface LobbyEvent
    permits LobbyEvent.SetWorldConfigAndPlayerSlot, LobbyEvent.SetPlayers, LobbyEvent.StartGame, LobbyEvent.Chat {

  @Serdeable
  @JsonTypeName("SetWorldConfigAndPlayerSlot")
  record SetWorldConfigAndPlayerSlot(@Nullable Game game, IslandConfig islandConfig, short playerSlot)
      implements LobbyEvent {
    public SetWorldConfigAndPlayerSlot {
      Objects.requireNonNull(islandConfig, "islandConfig");
    }
  }

  @Serdeable
  @JsonTypeName("SetPlayers")
  record SetPlayers(List<LobbyPlayerSlot> players) implements LobbyEvent {
    public SetPlayers {
      players = List.copyOf(players);
    }
  }

  @Serdeable
  @JsonTypeName("StartGame")
  record StartGame(int sessionId) implements LobbyEvent {}

  @Serdeable
  @JsonTypeName("Chat")
  record Chat(int playerSlot, String text) implements LobbyEvent {
    public Chat {
      Objects.requireNonNull(text, "text");
    }
  }
}
