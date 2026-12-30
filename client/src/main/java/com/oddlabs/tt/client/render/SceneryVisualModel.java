package com.oddlabs.tt.client.render;

import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.SceneryModel;
import com.oddlabs.tt.simulation.model.StatueScenery;
import org.jspecify.annotations.Nullable;

/// Client-side visual state and animation playback for {@link SceneryModel} instances.
final class SceneryVisualModel extends AbstractVisualModel implements AnimatedVisualModel {
  private static final float TIME_SCALE = 1f / 2.5f;
  private static final float CAPTIVE_CYCLE = 1f;
  private static final float NO_WRAP_CYCLE = -1f;

  private final int animation;
  private final @Nullable String animationName;
  private final float cycleSeconds;
  private final boolean animated;
  private float animTicks;

  SceneryVisualModel(SceneryModel scenery) {
    super(scenery);
    switch (scenery) {
      case CaptiveScenery _ -> {
        this.animation = UnitAnimation.THROWING.ordinal();
        this.animationName = UnitAnimation.THROWING.clipName();
        this.cycleSeconds = CAPTIVE_CYCLE;
        this.animated = true;
        this.animTicks = initialPhase(scenery.getPositionX(), scenery.getPositionY());
      }
      case GodScenery _ -> {
        this.animation = UnitAnimation.THOR.ordinal();
        this.animationName = UnitAnimation.THOR.clipName();
        this.cycleSeconds = NO_WRAP_CYCLE;
        this.animated = true;
        this.animTicks = 0f;
      }
      case StatueScenery _, RallyPointScenery _ -> {
        this.animation = 0;
        this.animationName = null;
        this.cycleSeconds = NO_WRAP_CYCLE;
        this.animated = false;
        this.animTicks = 0f;
      }
    }
  }

  private static float initialPhase(float x, float y) {
    return VisualHash.unitFloat(VisualHash.mix64(VisualHash.packFloats(x, y)));
  }

  @Override
  public int getAnimation() {
    return animation;
  }

  @Override
  public @Nullable String getAnimationName() {
    return animationName;
  }

  @Override
  public float getAnimationTicks() {
    return animTicks;
  }

  @Override
  protected boolean isSelfExpired() {
    return !getModel().isRegistered();
  }

  @Override
  public void update(float dt) {
    super.update(dt);
    if (animated) {
      animTicks += dt * TIME_SCALE;
      if (cycleSeconds > 0f && animTicks > cycleSeconds) {
        animTicks = 0f;
      }
    }
  }

  @Override
  public void visit(RenderState renderState) {
    renderState.visitSceneryModel((SceneryModel) getModel());
  }
}
