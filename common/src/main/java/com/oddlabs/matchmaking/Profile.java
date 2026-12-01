package com.oddlabs.matchmaking;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Player profile statistics and nickname for matchmaking identity and rankings.
@Serdeable
public final class Profile {

  private final String nick;
  private final int rating;
  private final int wins;
  private final int losses;
  private final int invalid;
  private final int revision;

  @JsonCreator
  public Profile(
      @JsonProperty("nick") String nick,
      @JsonProperty("rating") int rating,
      @JsonProperty("wins") int wins,
      @JsonProperty("losses") int losses,
      @JsonProperty("invalid") int invalid,
      @JsonProperty("revision") int revision) {
    this.nick = Objects.requireNonNull(nick, "nick");
    this.rating = rating;
    this.wins = wins;
    this.losses = losses;
    this.invalid = invalid;
    this.revision = revision;
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof Profile otherProfile
        && rating == otherProfile.rating
        && wins == otherProfile.wins
        && losses == otherProfile.losses
        && invalid == otherProfile.invalid
        && revision == otherProfile.revision
        && nick.equals(otherProfile.nick);
  }

  @Override
  public int hashCode() {
    return Objects.hash(nick, rating, wins, losses, invalid, revision);
  }

  @Override
  public String toString() {
    return nick;
  }

  public String getNick() {
    return nick;
  }

  public int getRating() {
    return rating;
  }

  public int getWins() {
    return wins;
  }

  public int getLosses() {
    return losses;
  }

  public int getInvalid() {
    return invalid;
  }

  public int getRevision() {
    return revision;
  }
}
