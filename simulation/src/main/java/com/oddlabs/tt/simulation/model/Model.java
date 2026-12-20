package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.landscape.World;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Represents a world entity with visual representation and world association.
public abstract class Model extends Element<Model> implements Distributable {
  private final World world;

  // Ground height when groundBased is true.
  private float baseZ;

  // If true, the model is positioned relative to the terrain at (x, y).
  private boolean groundBased = true;

  private int distributable_id = Distributable.NO_ID;

  protected Model(World world) {
    super(world.getElementRoot());
    this.world = world;
  }

  @Override
  protected Model self() {
    return this;
  }

  public boolean isDead() {
    return !isRegistered();
  }

  @Override
  public int getId() {
    return distributable_id;
  }

  @Override
  public void setId(int id) {
    this.distributable_id = id;
  }

  public float getOffsetZ() {
    return 0f;
  }

  /// Returns local-space bounding boxes, or null if unbounded.
  protected abstract @Nullable List<FixedBounds> getLocalBounds();

  protected void updateBounds() {
    var modelBounds = getLocalBounds();
    if (modelBounds != null && !modelBounds.isEmpty()) {
      FixedBounds unitBounds = modelBounds.getFirst();
      float x = getPositionX();
      float y = getPositionY();
      float z = getPositionZ();
      float error = getZError();
      setBounds(
          unitBounds.minX() + x,
          unitBounds.maxX() + x,
          unitBounds.minY() + y,
          unitBounds.maxY() + y,
          unitBounds.minZ() + z - error,
          unitBounds.maxZ() + z + error);
    }
  }

  protected float getZError() {
    return 0f;
  }

  protected final float getLandscapeError() {
    return world.getHeightMap().getLeafFromCoordinates(getPositionX(), getPositionY()).getMaxError();
  }

  public final World getWorld() {
    return world;
  }

  @Override
  public final void setPosition(float x, float y) {
    super.setPosition(x, y);
    groundBased = true;
    reinsert();
  }

  public final void setPosition(float x, float y, float z) {
    super.setPosition(x, y);
    baseZ = z;
    groundBased = false;
    updateModelInternal();
  }

  @Override
  public void register() {
    if (groundBased) {
      baseZ = world.getHeightMap().getNearestHeight(getPositionX(), getPositionY());
    }
    setPositionZ(baseZ + getOffsetZ());
    updateBounds();
    onReinsert();
    super.register();
  }

  /// Called after the model's position or bounds are updated.
  protected void onReinsert() {
    // No-op by default
  }

  public final void reinsert() {
    if (isRegistered()) {
      if (groundBased) {
        baseZ = world.getHeightMap().getNearestHeight(getPositionX(), getPositionY());
      }
      updateModelInternal();
    }
  }

  @Override
  public void remove() {
    super.remove();
    world.getNotificationListener().onModelRemoved(this);
  }

  private void updateModelInternal() {
    setPositionZ(baseZ + getOffsetZ());
    updateBounds();
    onReinsert();
    if (isRegistered()) {
      reregister();
    }
  }
}
