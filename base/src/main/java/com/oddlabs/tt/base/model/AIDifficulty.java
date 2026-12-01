package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Artificial intelligence personality and difficulty profiles for bots and campaign scenarios. Keep declaration order
/// of NONE through HARD aligned with map-code difficulty indices.
@Serdeable
public enum AIDifficulty {
  NONE,
  EASY,
  NORMAL,
  HARD,
  TOWER_TUTORIAL,
  CHIEFTAIN_TUTORIAL,
  BATTLE_TUTORIAL,
  PASSIVE_CAMPAIGN,
  NEUTRAL_CAMPAIGN
}
