package com.oddlabs.tt.simulation;

import com.oddlabs.tt.base.model.GameSpeed;

/// Foundational simulation configuration constants and defaults.
public final class SimulationConfig {
  public static final float SEA_LEVEL = 0.1f;
  public static final boolean DEFAULT_RUN_AI = true;
  public static final GameSpeed DEFAULT_GAME_SPEED = GameSpeed.NORMAL;

  private SimulationConfig() {}
}
