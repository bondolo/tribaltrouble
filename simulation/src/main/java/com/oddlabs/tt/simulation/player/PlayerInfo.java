package com.oddlabs.tt.simulation.player;

import com.oddlabs.tt.base.model.Tribe;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/// Player identification and configuration data.
@Serdeable
public record PlayerInfo(int team, Tribe tribe, String name) {

  public static final int TEAM_NEUTRAL = -1;

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof PlayerInfo player && team == player.team && tribe == player.tribe;
  }

  @Override
  public int hashCode() {
    return 31 * team + tribe.hashCode();
  }

  @Override
  public String toString() {
    return name;
  }
}
