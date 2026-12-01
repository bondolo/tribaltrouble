package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Participant descriptor identifying a human player's matchmaking ID, nick, team, and faction in a game session.
@Serdeable
public record Participant(int matchId, String nick, int team, int faction) {
  public Participant {
    Objects.requireNonNull(nick, "nick");
  }

  public boolean validate() {
    return team >= 0 && team < MatchmakingConstants.MAX_PLAYERS;
  }

  @Override
  public int hashCode() {
    return matchId ^ team;
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof Participant other_part
        && matchId == other_part.matchId
        && team == other_part.team
        && faction == other_part.faction;
  }
}
