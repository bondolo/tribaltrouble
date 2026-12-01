package com.oddlabs.matchmaking;

import com.oddlabs.net.SerdePayload;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Directory entry representing a hosted multiplayer game advertised on the matchmaking server. The game descriptor is
/// an opaque payload interpreted by the game-specific client and server.
@Serdeable
public record GameHost(SerdePayload game, int hostId, int revision) {
  public GameHost {
    Objects.requireNonNull(game, "game");
  }
}
