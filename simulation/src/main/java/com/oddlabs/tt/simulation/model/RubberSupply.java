package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.animation.Animated;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.pathfinder.Movable;
import com.oddlabs.tt.simulation.pathfinder.PathTracker;
import com.oddlabs.tt.simulation.pathfinder.Region;
import com.oddlabs.tt.simulation.pathfinder.TargetTrackerAlgorithm;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;

/// Represents a rubber resource, visually represented as a chicken.
public final class RubberSupply extends SupplyModel implements Animated, Movable {
  /// Behavioral states of a rubber chicken supply.
  public enum State {
    IDLING(1f / (50f / 25f)),
    PECKING(1f / (120f / 50f)),
    DYING(0f),
    RUNNING(0f),
    FLYING(0f);

    private final float decisionRate;

    State(float decisionRate) {
      this.decisionRate = decisionRate;
    }

    float decisionRate() {
      return decisionRate;
    }
  }

  private final PathTracker path_tracker;
  private final int start_grid_x;
  private final int start_grid_y;

  private final RubberGroup group;
  private final SimulationRules.RubberRules rubberRules;

  private float decision_progress = 0f;
  private State state = State.IDLING;
  private int state_epoch = 0;
  private boolean is_hit = false;
  private boolean spawning;
  private float spawn_time;

  public RubberSupply(
      World world, int grid_x, int grid_y, float x, float y, RubberGroup group, float spawn_x, float spawn_y) {
    super(
        world,
        grid_x,
        grid_y,
        x,
        y,
        world.getRules().supplies().initialCount(SupplyType.RUBBER),
        false,
        world.getSimulationData().supplyGeometry().chickenBounds());
    this.path_tracker = new PathTracker(world.getUnitGrid(), this);
    this.group = group;
    this.rubberRules = world.getRules().rubber();
    start_grid_x = grid_x;
    start_grid_y = grid_y;

    float dx = x - spawn_x;
    float dy = y - spawn_y;
    float inv_len = 1f / (float) Math.hypot(dx, dy);
    setDirection(dx * inv_len, dy * inv_len);
    if (AppConfig.LEGACY_DETERMINISTIC) {
      world.getRandom().nextFloat();
      spawning = true;
    }
    setState(State.IDLING);
  }

  @Override
  public Supply respawn() {
    throw new UnsupportedOperationException("RubberSupply cannot respawn");
  }

  @Override
  public PathTracker getTracker() {
    return path_tracker;
  }

  @Override
  public boolean isMoving() {
    return false;
  }

  @Override
  public void free() {
    getWorld().getUnitGrid().freeGrid(getGridX(), getGridY(), this);
  }

  @Override
  public void occupy() {
    getWorld().getUnitGrid().occupyGrid(getGridX(), getGridY(), this);
  }

  @Override
  public void setGridPosition(int grid_x, int grid_y) {
    Region current_region = getWorld().getUnitGrid().getRegion(getGridX(), getGridY());
    Region new_region = getWorld().getUnitGrid().getRegion(grid_x, grid_y);
    if (current_region != new_region) {
      current_region.unregisterSupply(this);
      new_region.registerSupply(this);
    }
    super.setGridPosition(grid_x, grid_y);
  }

  @Override
  public void markBlocking() {}

  public boolean isHit() {
    return is_hit;
  }

  @Override
  public void animate(float dt) {
    if (spawning) {
      spawn_time += dt;
      if (spawn_time >= 2f) {
        spawning = false;
      }
      return;
    }
    if (state == State.FLYING || state == State.RUNNING) {
      fly(dt);
    } else if (!is_hit) {
      decision_progress += state.decisionRate() * dt;
      if (decision_progress >= 1f) {
        float random = getWorld().getRandom().nextFloat();
        if (random < .75) {
          setState(State.IDLING);
          if (random < .05) {
            if (AppConfig.LEGACY_DETERMINISTIC) {
              getWorld().getRandom().nextInt(4);
            }
            getWorld().getNotificationListener().onChickenCluck(this);
          }
        } else if (random < .85) {
          // move
          int maxMoveGrids = rubberRules.maxMoveGridRadius();
          int new_grid_x;
          int new_grid_y;
          if (AppConfig.LEGACY_DETERMINISTIC) {
            new_grid_x = start_grid_x + (int) ((getWorld().getRandom().nextFloat() * 2 - 1) * maxMoveGrids);
            new_grid_y = start_grid_y + (int) ((getWorld().getRandom().nextFloat() * 2 - 1) * maxMoveGrids);
          } else {
            new_grid_x = start_grid_x + getWorld().getRandom().nextInt(-maxMoveGrids, maxMoveGrids + 1);
            new_grid_y = start_grid_y + getWorld().getRandom().nextInt(-maxMoveGrids, maxMoveGrids + 1);
          }
          UnitGrid grid = getWorld().getUnitGrid();
          if (new_grid_x >= 0
              && new_grid_y >= 0
              && new_grid_x < grid.getGridSize()
              && new_grid_y < grid.getGridSize()) {
            Target target = grid.findGridTarget(new_grid_x, new_grid_y, false);
            if (target != null) {
              path_tracker.setTarget(new TargetTrackerAlgorithm(grid, 0f, target));
              float move_random = getWorld().getRandom().nextFloat();
              if (move_random < .25f) {
                setState(State.FLYING);
                getWorld().getNotificationListener().onChickenPeck(this);
              } else {
                setState(State.RUNNING);
              }
            }
          }
        } else {
          setState(State.PECKING);
          if (random > .98f) {
            getWorld().getNotificationListener().onChickenPeck(this);
          }
        }
      }
    }
  }

  private void fly(float t) {
    float speed = rubberRules.speedMetersPerSecond();
    PathTracker.State trackerState = path_tracker.animate(speed * t);
    switch (trackerState) {
      case OK, OK_INTERRUPTIBLE -> {}
      case DONE, BLOCKED, SOFTBLOCKED -> setState(State.IDLING);
      default -> throw new IllegalStateException("Invalid tracker state: " + trackerState);
    }
  }

  private void setState(State state) {
    decision_progress = 0f;
    this.state = state;
    this.state_epoch++;
  }

  public State getState() {
    return state;
  }

  public int getStateEpoch() {
    return state_epoch;
  }

  @Override
  public boolean hit() {
    if (!is_hit) {
      is_hit = true;
      setState(State.DYING);
      getWorld().getNotificationListener().onChickenDeath(this);
      group.remove(this);
    }
    return super.hit();
  }

  @Override
  public SupplyType getSupplyType() {
    return SupplyType.RUBBER;
  }

  @Override
  protected float getZError() {
    return getLandscapeError();
  }

  @Override
  public void register() {
    super.register();
    getWorld().getAnimationManagerGameTime().registerAnimation(this);
  }

  @Override
  public void remove() {
    getWorld().getAnimationManagerGameTime().removeAnimation(this);
    super.remove();
  }
}
