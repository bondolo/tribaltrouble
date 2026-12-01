package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Playable tribes in the game. Keep declaration order aligned with lobby and map-code indices.
@Serdeable
public enum Tribe {
  NATIVES,
  VIKINGS
}
