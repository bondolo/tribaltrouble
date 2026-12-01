package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Leaderboard row summarizing a ranked player's position and match record.
@Serdeable
public record RankingEntry(int ranking, String name, int rating, int wins, int losses, int invalid) {
  public RankingEntry {
    Objects.requireNonNull(name, "name");
  }
}
