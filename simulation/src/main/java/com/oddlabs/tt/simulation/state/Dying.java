package com.oddlabs.tt.simulation.state;

import com.oddlabs.tt.simulation.model.Unit;

/// Death, corpse pause, and body persistence timer before removing a unit from the world.
public final class Dying implements UnitState {
  private static final float SECONDS_PER_DEATH = 3f;
  private static final float LYING_SECONDS = 1f;
  private static final float MOVING_SECONDS = 60f;

  private enum Phase {
    DYING,
    LYING,
    MOVING
  }

  private float phaseTime = SECONDS_PER_DEATH;
  private Phase phase = Phase.DYING;
  private boolean initialized;

  @Override
  public Transition decide(UnitContext context) {
    if (!initialized) {
      context.startAction(Unit.Pose.DYING, SECONDS_PER_DEATH);
      initialized = true;
    }
    return Transition.stay();
  }

  @Override
  public TickResult tick(float dt, UnitContext context) {
    phaseTime -= dt;
    if (phaseTime < 0) {
      switch (phase) {
        case DYING -> {
          phaseTime += LYING_SECONDS;
          phase = Phase.LYING;
        }
        case LYING -> {
          phaseTime += MOVING_SECONDS;
          phase = Phase.MOVING;
        }
        case MOVING -> context.removeFromWorld();
      }
    }
    return TickResult.UNINTERRUPTIBLE;
  }

  public float getElapsedTime() {
    return switch (phase) {
      case DYING -> SECONDS_PER_DEATH - phaseTime;
      case LYING -> SECONDS_PER_DEATH + (LYING_SECONDS - phaseTime);
      case MOVING -> SECONDS_PER_DEATH + LYING_SECONDS + (MOVING_SECONDS - phaseTime);
    };
  }
}
