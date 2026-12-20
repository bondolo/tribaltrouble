package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundsProvider;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.pathfinder.Occupant;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// World entity that represents static or ambient environment detail (scenery). Decoupled from rendering-bound keys;
/// stores its bounding box list directly.
public abstract sealed class SceneryModel extends Model implements Occupant
    permits StatueScenery, CaptiveScenery, GodScenery, RallyPointScenery {
  private final BoundsProvider boundsProvider;
  private final boolean occupy;
  private final @Nullable String name;
  private boolean registeredTarget = false;

  protected SceneryModel(
      World world,
      float x,
      float y,
      float dir_x,
      float dir_y,
      List<FixedBounds> bounds,
      boolean occupy,
      @Nullable String name) {
    this(world, x, y, dir_x, dir_y, boundsSnapshot(bounds), occupy, name);
  }

  private static BoundsProvider boundsSnapshot(List<FixedBounds> bounds) {
    List<FixedBounds> copy = List.copyOf(bounds);
    return () -> copy;
  }

  protected SceneryModel(
      World world,
      float x,
      float y,
      float dir_x,
      float dir_y,
      BoundsProvider boundsProvider,
      boolean occupy,
      @Nullable String name) {
    super(world);
    this.boundsProvider = boundsProvider;
    this.occupy = occupy;
    this.name = name;
    setPosition(x, y);
    setDirection(dir_x, dir_y);
    doRegister();
    if (occupy) {
      world.getUnitGrid().occupyGrid(getGridX(), getGridY(), this);
    }
  }

  public final @Nullable String getName() {
    return name;
  }

  protected void doRegister() {
    register();
    reinsert();
    getWorld().registerTarget(this);
    registeredTarget = true;
  }

  @Override
  public final void remove() {
    if (occupy) {
      getWorld().getUnitGrid().freeGrid(getGridX(), getGridY(), this);
    }
    super.remove();
    if (registeredTarget) {
      getWorld().unregisterTarget(this);
      registeredTarget = false;
    }
  }

  @Override
  public int getPenalty() {
    return Occupant.STATIC;
  }

  @Override
  public final int getGridX() {
    return UnitGrid.toGridCoordinate(getPositionX());
  }

  @Override
  public final int getGridY() {
    return UnitGrid.toGridCoordinate(getPositionY());
  }

  @Override
  public final float getSize() {
    throw new UnsupportedOperationException("SceneryModel does not have a size");
  }

  @Override
  public final boolean isDead() {
    return false;
  }

  public final boolean isOccupying() {
    return occupy;
  }

  @Override
  protected List<FixedBounds> getLocalBounds() {
    return boundsProvider.bounds();
  }
}
