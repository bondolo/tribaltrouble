package com.oddlabs.tt.base.event;

import com.oddlabs.tt.base.animation.AnimationManager;
import java.util.logging.Logger;

/// Coordinates animation managers and local event queues.
public final class LocalEventQueue implements AutoCloseable {
  private static final Logger logger = Logger.getLogger(LocalEventQueue.class.getName());

  private final StateChecksum checksum = new StateChecksum();
  private final AnimationManager manager = new AnimationManager();
  private final AnimationManager high_precision_manager = new AnimationManager();
  private float time = 0;

  public float getTime() {
    return time;
  }

  public long getMillis() {
    return high_precision_manager.getTick() * AnimationManager.ANIMATION_MILLISECONDS_PER_PRECISION_TICK;
  }

  @Override
  public void close() {
    logger.info("LocalEventQueue disposed.");
  }

  public AnimationManager getHighPrecisionManager() {
    return high_precision_manager;
  }

  public AnimationManager getManager() {
    return manager;
  }

  public int computeChecksum() {
    checksum.update(getManager().getTick());
    checksum.update(getHighPrecisionManager().getTick());
    manager.updateChecksum(checksum);
    high_precision_manager.updateChecksum(checksum);
    return checksum.getValue();
  }

  public void tickHighPrecision(float dt) {
    time += dt;
    getHighPrecisionManager().runAnimations(dt);
  }

  public void tickLowPrecision(float dt) {
    getManager().runAnimations(dt);
  }

  public void debugPrintAnimations() {
    getManager().debugPrintAnimations();
  }
}
