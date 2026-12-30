package com.oddlabs.tt.client.render;

import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.simulation.model.RubberSupply;

/// Client-side visual model managing chicken animation clip playback for {@link RubberSupply}.
final class RubberSupplyVisualModel extends AbstractSupplyVisualModel<RubberSupply> implements AnimatedVisualModel {
  private static final float IDLE_SPEED = 1f / (50f / 25f);
  private static final float PECK_SPEED = 1f / (120f / 50f);
  private static final float DIE_SPEED = 1f / (150f / 50f);
  private static final float MOVE_SPEED = 8f;

  private int lastStateEpoch;
  private float animTicks;

  RubberSupplyVisualModel(RubberSupply supplyModel, SpriteKey spriteKey) {
    super(supplyModel, spriteKey);
    this.lastStateEpoch = supplyModel.getStateEpoch();
  }

  private void syncState() {
    int currentEpoch = getModel().getStateEpoch();
    if (currentEpoch != lastStateEpoch) {
      lastStateEpoch = currentEpoch;
      animTicks = 0f;
    }
  }

  private static float clipSpeed(RubberSupply.State state) {
    return switch (state) {
      case IDLING -> IDLE_SPEED;
      case PECKING -> PECK_SPEED;
      case DYING -> DIE_SPEED;
      case RUNNING, FLYING -> MOVE_SPEED;
    };
  }

  private static String clipName(RubberSupply.State state) {
    return switch (state) {
      case IDLING -> "idle";
      case PECKING -> "peck";
      case DYING -> "die";
      case RUNNING -> "run";
      case FLYING -> "fly";
    };
  }

  @Override
  public int getAnimation() {
    syncState();
    return getModel().getState().ordinal();
  }

  @Override
  public String getAnimationName() {
    syncState();
    return clipName(getModel().getState());
  }

  @Override
  public float getAnimationTicks() {
    syncState();
    return animTicks;
  }

  @Override
  public void update(float dt) {
    super.update(dt);
    syncState();
    animTicks += clipSpeed(getModel().getState()) * dt;
  }

  @Override
  public void visit(RenderState rs) {
    syncState();
    rs.visitRubberSupply(getModel());
  }
}
