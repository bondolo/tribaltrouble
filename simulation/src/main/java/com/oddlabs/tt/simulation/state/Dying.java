package com.oddlabs.tt.simulation.state;

import com.oddlabs.tt.simulation.model.SimulationRules;
import com.oddlabs.tt.simulation.model.Unit;

/// Death, corpse pause, and body persistence timer before removing a unit from the world.
public final class Dying implements UnitState {
  private enum Phase {
    DYING,
    LYING,
    MOVING
  }

  private final SimulationRules.DeathRules deathRules;
  private float phaseTime;
  private Phase phase = Phase.DYING;
  private boolean initialized;

  public Dying(SimulationRules.DeathRules deathRules) {
    this.deathRules = deathRules;
    this.phaseTime = deathRules.animationSeconds();
  }

  @Override
  public Transition decide(UnitContext context) {
    if (!initialized) {
      context.startAction(Unit.Pose.DYING, deathRules.animationSeconds());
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
          phaseTime += deathRules.lyingSeconds();
          phase = Phase.LYING;
        }
        case LYING -> {
          phaseTime += deathRules.corpsePersistenceSeconds();
          phase = Phase.MOVING;
        }
        case MOVING -> context.removeFromWorld();
      }
    }
    return TickResult.UNINTERRUPTIBLE;
  }

  public float getElapsedTime() {
    float animationSeconds = deathRules.animationSeconds();
    float lyingSeconds = deathRules.lyingSeconds();
    return switch (phase) {
      case DYING -> animationSeconds - phaseTime;
      case LYING -> animationSeconds + (lyingSeconds - phaseTime);
      case MOVING -> animationSeconds + lyingSeconds + (deathRules.corpsePersistenceSeconds() - phaseTime);
    };
  }
}
