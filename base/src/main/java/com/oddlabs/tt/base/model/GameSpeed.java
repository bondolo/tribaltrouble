package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Simulation speeds available to a game.
@Serdeable
public enum GameSpeed {
  PAUSE,
  SLOW,
  NORMAL,
  FAST,
  LUDICROUS
}
