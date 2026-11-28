package com.oddlabs.tt.simulation.player;

/// Reason a submitted [PlayerCommand] or player domain action could not be applied.
public enum CommandRejectionReason {
  ENTITY_NOT_FOUND,
  NOT_OWNED,
  OUT_OF_BOUNDS,
  INVALID_AMOUNT,
  UNSUPPORTED_ACTION,
  ILLEGAL_PLACEMENT
}
