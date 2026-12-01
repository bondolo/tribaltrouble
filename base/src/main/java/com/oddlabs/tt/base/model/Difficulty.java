package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Game difficulty levels for campaign scenarios and AI opponents.
@Serdeable
public enum Difficulty {
  EASY,
  NORMAL,
  HARD
}
