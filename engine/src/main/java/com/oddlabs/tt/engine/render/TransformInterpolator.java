package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.simulation.TickListener;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.Model;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.LongSupplier;

/// Tracks per-tick transform baselines and sub-tick wall-clock interpolation alpha for rendered simulation models.
public final class TransformInterpolator implements AutoCloseable {
  private static final float MAX_INTERPOLATION_DELTA = 5f;

  private static final class Pose {
    private float prevX;
    private float prevY;
    private float prevZ;
    private float prevDirX;
    private float prevDirY;

    private float currX;
    private float currY;
    private float currZ;
    private float currDirX;
    private float currDirY;

    Pose(Model model) {
      reset(model);
    }

    void reset(Model model) {
      currX = model.getPositionX();
      currY = model.getPositionY();
      currZ = model.getPositionZ();
      currDirX = model.getDirectionX();
      currDirY = model.getDirectionY();
      prevX = currX;
      prevY = currY;
      prevZ = currZ;
      prevDirX = currDirX;
      prevDirY = currDirY;
    }

    void advance(Model model) {
      prevX = currX;
      prevY = currY;
      prevZ = currZ;
      prevDirX = currDirX;
      prevDirY = currDirY;
      currX = model.getPositionX();
      currY = model.getPositionY();
      currZ = model.getPositionZ();
      currDirX = model.getDirectionX();
      currDirY = model.getDirectionY();
    }
  }

  private final World world;
  private final LongSupplier nanoClock;
  private final TickListener tickListener = this::onTick;
  private final IdentityHashMap<Model, Pose> poses = new IdentityHashMap<>();
  private long lastTickNanos;
  private boolean closed;

  public TransformInterpolator(World world) {
    this(world, System::nanoTime);
  }

  public TransformInterpolator(World world, LongSupplier nanoClock) {
    this.world = world;
    this.nanoClock = nanoClock;
    this.lastTickNanos = nanoClock.getAsLong();
    world.addTickListener(tickListener);
  }

  public void onTick() {
    lastTickNanos = nanoClock.getAsLong();
    Iterator<Map.Entry<Model, Pose>> it = poses.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<Model, Pose> entry = it.next();
      Model model = entry.getKey();
      if (!model.isRegistered()) {
        it.remove();
      } else {
        entry.getValue().advance(model);
      }
    }
  }

  public float getAlpha() {
    float secondsPerTick = world.getSecondsPerTick();
    if (secondsPerTick <= 0f) {
      return 1.0f;
    }
    long tickDurationNanos = (long) (secondsPerTick * 1_000_000_000L);
    if (tickDurationNanos <= 0L) {
      return 1.0f;
    }
    long elapsed = nanoClock.getAsLong() - lastTickNanos;
    if (elapsed <= 0L) {
      return 0.0f;
    }
    if (elapsed >= tickDurationNanos) {
      return 1.0f;
    }
    return (float) elapsed / (float) tickDurationNanos;
  }

  public void capture(Model model) {
    Pose pose = poses.get(model);
    if (pose == null) {
      poses.put(model, new Pose(model));
    } else {
      pose.reset(model);
    }
  }

  public void remove(Model model) {
    poses.remove(model);
  }

  private Pose getOrCreatePose(Model model) {
    return poses.computeIfAbsent(model, Pose::new);
  }

  private static float interpolatePosition(float current, float prev, float alpha) {
    if (alpha >= 1f) {
      return current;
    }
    float delta = current - prev;
    return Math.abs(delta) > MAX_INTERPOLATION_DELTA ? current : prev + alpha * delta;
  }

  public float getPositionX(Model model, float alpha) {
    Pose pose = getOrCreatePose(model);
    return interpolatePosition(model.getPositionX(), pose.prevX, alpha);
  }

  public float getPositionY(Model model, float alpha) {
    Pose pose = getOrCreatePose(model);
    return interpolatePosition(model.getPositionY(), pose.prevY, alpha);
  }

  public float getPositionZ(Model model, float alpha) {
    Pose pose = getOrCreatePose(model);
    return interpolatePosition(model.getPositionZ(), pose.prevZ, alpha);
  }

  public float getAngle(Model model, float alpha) {
    Pose pose = getOrCreatePose(model);
    float currAngle = (float) Math.atan2(model.getDirectionY(), model.getDirectionX());
    if (alpha >= 1f) {
      return currAngle;
    }
    float prevAngle = (float) Math.atan2(pose.prevDirY, pose.prevDirX);
    float diff = (currAngle - prevAngle) % ((float) (2 * Math.PI));
    if (diff > Math.PI) {
      diff -= (float) (2 * Math.PI);
    } else if (diff < -Math.PI) {
      diff += (float) (2 * Math.PI);
    }
    return prevAngle + alpha * diff;
  }

  public float getPositionX(Model model) {
    return getPositionX(model, getAlpha());
  }

  public float getPositionY(Model model) {
    return getPositionY(model, getAlpha());
  }

  public float getPositionZ(Model model) {
    return getPositionZ(model, getAlpha());
  }

  public float getAngle(Model model) {
    return getAngle(model, getAlpha());
  }

  @Override
  public void close() {
    if (!closed) {
      closed = true;
      world.removeTickListener(tickListener);
      poses.clear();
    }
  }
}
