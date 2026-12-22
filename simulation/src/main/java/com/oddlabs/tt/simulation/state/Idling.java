package com.oddlabs.tt.simulation.state;

import static com.oddlabs.tt.simulation.model.Ability.ATTACK;

import com.oddlabs.tt.simulation.landscape.LandscapeTarget;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;

/// Default resting state that periodically scans for nearby enemies and initiates combat or leashed pursuit.
public final class Idling implements UnitState {
  private final int scanRange;
  private final boolean canMove;
  private float redecideTime;

  public Idling(int scanRange, boolean canMove) {
    this.scanRange = scanRange;
    this.canMove = canMove;
  }

  int getScanRange() {
    return scanRange;
  }

  private boolean shouldSleep(float dt) {
    redecideTime -= dt;
    return redecideTime > 0;
  }

  @Override
  public Transition decide(UnitContext context) {
    if (shouldSleep(0f)) {
      return Transition.stay();
    }
    float minDelay = context.getRules().units().idleScanDelayMinSeconds();
    float maxDelay = context.getRules().units().idleScanDelayMaxSeconds();
    boolean canAttack = context.hasAbility(ATTACK);
    if (canAttack || context.isLegacyDeterministic()) {
      redecideTime = minDelay + context.nextRandomFloat() * (maxDelay - minDelay);
    } else {
      redecideTime = maxDelay;
    }
    Selectable<?> enemy = canAttack ? context.scanForEnemy(scanRange) : null;
    if (enemy != null) {
      if (canMove) {
        Walking leashWalk = new Walking(new LandscapeTarget(context.getGridX(), context.getGridY()), true, this);
        return Transition.to(new Hunting(enemy, leashWalk));
      }
      return Transition.to(new Hunting(enemy, false, this));
    }
    return Transition.stay();
  }

  @Override
  public TickResult tick(float dt, UnitContext context) {
    context.setPose(Unit.Pose.IDLE);
    return shouldSleep(dt) ? TickResult.INTERRUPTIBLE : TickResult.DONE;
  }
}
