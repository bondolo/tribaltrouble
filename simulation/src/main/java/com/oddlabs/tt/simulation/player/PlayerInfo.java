package com.oddlabs.tt.simulation.player;

import com.oddlabs.tt.base.model.Tribe;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Player identification and configuration data.
@Serdeable
public record PlayerInfo(int team, Tribe tribe, String name) {

  public static final int TEAM_NEUTRAL = -1;

  public PlayerInfo {
    Objects.requireNonNull(tribe, "tribe");
    Objects.requireNonNull(name, "name");
  }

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
