package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Presence descriptor for a player inside a matchmaking chat room.
@Serdeable
public record ChatRoomUser(String nick, boolean playing) {
  public ChatRoomUser {
    Objects.requireNonNull(nick, "nick");
  }

  @Override
  public int hashCode() {
    return nick.hashCode();
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof ChatRoomUser user && user.nick.equals(nick);
  }
}
