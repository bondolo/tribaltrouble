package com.oddlabs.tt.net;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Non-simulation peer-to-peer messages (in-game chat and map beacons) relayed via the Router.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
sealed interface PeerHubMessage permits PeerHubMessage.Chat, PeerHubMessage.Beacon {
  @Serdeable
  @JsonTypeName("Chat")
  record Chat(String text, boolean team) implements PeerHubMessage {
    public Chat {
      Objects.requireNonNull(text, "text");
    }
  }

  @Serdeable
  @JsonTypeName("Beacon")
  record Beacon(float x, float y) implements PeerHubMessage {}
}
