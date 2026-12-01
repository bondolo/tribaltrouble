package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Player profile statistics and nickname for matchmaking identity and rankings.
@Serdeable
public record Profile(String nick, int rating, int wins, int losses, int invalid, int revision) {
  public Profile {
    Objects.requireNonNull(nick, "nick");
  }

  @Override
  public String toString() {
    return nick;
  }
}
