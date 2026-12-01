package com.oddlabs.tt.base.matchmaking;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Immutable matchmaking and lobby game configuration descriptor.
@Serdeable
public record Game(
    String name,
    MapSize size,
    Terrain terrainType,
    byte hills,
    byte trees,
    byte supplies,
    boolean rated,
    GameSpeed gamespeed,
    String mapcode,
    float randomStartPos,
    int maxUnitCount) {

  public static final int MIN_LENGTH = 2;
  public static final int MAX_LENGTH = 30;

  public Game {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(size, "size");
    Objects.requireNonNull(terrainType, "terrainType");
    Objects.requireNonNull(gamespeed, "gamespeed");
    Objects.requireNonNull(mapcode, "mapcode");
    if (name.length() < MIN_LENGTH || name.length() > MAX_LENGTH) {
      throw new IllegalArgumentException("Invalid game name length: " + name.length());
    }
  }
}
