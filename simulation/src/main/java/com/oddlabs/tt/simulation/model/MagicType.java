package com.oddlabs.tt.simulation.model;

import io.micronaut.serde.annotation.Serdeable;

/// Defines the types of chieftain magic spells available in the game.
@Serdeable
public enum MagicType {
  POISON_FOG,
  LIGHTNING_CLOUD,
  STUN,
  SONIC_BLAST
}
