package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Summary entry describing an active matchmaking chat room and its user count.
@Serdeable
public record ChatRoomEntry(String name, int numJoined) {
  public ChatRoomEntry {
    Objects.requireNonNull(name, "name");
  }
}
