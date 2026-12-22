package com.oddlabs.tt.simulation.state;

import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.Unit;

/// Construction and repair state consuming wood via `Harvesting`, walking to the building, and hammering repairs.
public final class Repairing implements UnitState {
  private enum Phase {
    HARVEST,
    REPAIR
  }

  private final Building building;
  private final UnitState fallbackState;
  private final GiveUpTracker<Phase> giveUpTracker = new GiveUpTracker<>(Phase.class);
  private final RepairCyclePhase repairPhase = new RepairCyclePhase();

  public Repairing(Building building, UnitState fallbackState) {
    this.building = building;
    this.fallbackState = fallbackState;
  }

  public Building getBuilding() {
    return building;
  }

  @Override
  public Transition decide(UnitContext context) {
    repairPhase.reset();
    if (building.isDead()) {
      return Transition.to(fallbackState);
    }
    if (context.getCarriedSupplyType() == SupplyType.WOOD && context.getCarriedSupplyCount() > 0) {
      giveUpTracker.reset(Phase.HARVEST);
      if (context.isCloseEnough(0f, building)) {
        if (building.isDamaged()) {
          repairPhase.start(building, context);
          return Transition.stay();
        }
        if (context.isFriendlySupplyContainerBuilding(building)) {
          return Transition.to(new EnteringBuilding(building, fallbackState));
        }
        return Transition.to(fallbackState);
      }
      if (giveUpTracker.shouldGiveUp(Phase.REPAIR)) {
        return Transition.to(fallbackState);
      }
      context.initWalkTarget(building, 0f);
      return Transition.walk(false);
    }
    giveUpTracker.reset(Phase.REPAIR);
    if (!giveUpTracker.shouldGiveUp(Phase.HARVEST)) {
      return Transition.to(new Harvesting(null, SupplyType.WOOD, this));
    }
    return Transition.to(fallbackState);
  }

  @Override
  public TickResult tick(float dt, UnitContext context) {
    return repairPhase.isActive() ? repairPhase.tick(dt, context, building) : TickResult.DONE;
  }

  boolean isRepairActive() {
    return repairPhase.isActive();
  }

  @Override
  public UnitState getFallbackState() {
    return fallbackState;
  }

  @Override
  public void resetGiveUpCounters() {
    giveUpTracker.resetAll();
  }

  /// Consumes 1 wood upfront and executes repair cycles up to `repairsPerWood`.
  static final class RepairCyclePhase {
    private boolean active;
    private float cycleTime;
    private int repairs;
    private boolean sound;

    void reset() {
      this.active = false;
    }

    void start(Building building, UnitContext context) {
      this.active = true;
      this.repairs = 0;
      context.aimAtTarget(building);
      restartCycle(context);
      context.consumeOneWoodForRepair();
    }

    boolean isActive() {
      return active;
    }

    private void restartCycle(UnitContext context) {
      cycleTime = 0f;
      sound = false;
      context.startAction(Unit.Pose.ACTING, context.getRules().units().repairCycleSeconds());
    }

    TickResult tick(float dt, UnitContext context, Building building) {
      float secondsPerCycle = context.getRules().units().repairCycleSeconds();
      int repairsPerSupply = context.getRules().units().repairsPerWood();
      cycleTime += dt;
      if (cycleTime > context.getWeaponSecondsPerRelease(1f / secondsPerCycle) && !sound) {
        sound = true;
        context.onRepairSwing();
      }
      if (cycleTime > secondsPerCycle) {
        restartCycle(context);
        repairs++;
        if (building.isDead() || (building.isBuilt() && !building.isDamaged())) {
          return TickResult.DONE;
        }
        context.applyRepairPoint(building);
      }
      return repairs == repairsPerSupply ? TickResult.DONE : TickResult.INTERRUPTIBLE;
    }
  }
}
