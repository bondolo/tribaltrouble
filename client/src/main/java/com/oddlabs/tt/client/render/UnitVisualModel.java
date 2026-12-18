package com.oddlabs.tt.client.render;

import static com.oddlabs.tt.simulation.model.Ability.BUILD;
import static com.oddlabs.tt.simulation.model.Ability.THROW;

import com.oddlabs.tt.effects.particle.BalancedParametricEmitter;
import com.oddlabs.tt.effects.particle.StunFunction;
import com.oddlabs.tt.effects.render.EmitterAttachedAccessory;
import com.oddlabs.tt.engine.render.Accessory;
import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.TextureKey;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.util.Color;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;

/// {@link VisualModel} implementation for units managing carried resources, stun particle effects, and dynamic status
/// accessories.
final class UnitVisualModel extends SelectableVisualModel<Unit> implements AnimatedVisualModel {
  static final float IDLE_SPEED = 1f / 2.5f;
  static final float DEATH_ANIM_SECONDS = 3f;
  static final float DEATH_LYING_SECONDS = 1f;
  static final float DEATH_SINK_SECONDS = 60f;
  static final float DEATH_SINK_METERS = 3f;

  private final Unit unit;
  private final TextureKey[] starTextures;
  private Matrix4f @Nullable [] evaluatedBones;
  private int evaluatedAnimation = -1;
  private float evaluatedTicks = -1f;
  private Unit.Pose lastPose;
  private int lastActionEpoch;
  private float animTicks;
  private boolean deathInitialized;
  private float deathElapsed;

  UnitVisualModel(
      Unit unit,
      @Nullable Map<SupplyType, SpriteKey> carriedSupplySprites,
      @Nullable SpriteKey weaponSprite,
      TextureKey[] starTextures) {
    super(unit);
    this.unit = unit;
    this.starTextures = starTextures;
    this.lastPose = unit.getPose();
    this.lastActionEpoch = unit.getActionEpoch();
    if (unit.isDead()) {
      this.deathInitialized = true;
      this.lastPose = Unit.Pose.DYING;
      this.deathElapsed = Math.max(0f, unit.getDeathElapsedTime());
      this.animTicks = this.deathElapsed / DEATH_ANIM_SECONDS;
    }
    if (unit.hasAbility(BUILD) && carriedSupplySprites != null) {
      addAccessory(new CarriedResourceAccessory(unit, carriedSupplySprites));
    }
    if (unit.hasAbility(THROW) && weaponSprite != null) {
      addAccessory(new WeaponAccessory(unit, this, weaponSprite));
    }
  }

  private void syncPose() {
    if (unit.isDead()) {
      if (!deathInitialized) {
        deathInitialized = true;
        deathElapsed = Math.max(0f, unit.getDeathElapsedTime());
        animTicks = deathElapsed / DEATH_ANIM_SECONDS;
        lastPose = Unit.Pose.DYING;
        lastActionEpoch = unit.getActionEpoch();
      }
      return;
    }
    Unit.Pose currentPose = unit.getPose();
    int currentEpoch = unit.getActionEpoch();
    if (currentPose != lastPose || currentEpoch != lastActionEpoch) {
      lastPose = currentPose;
      lastActionEpoch = currentEpoch;
      animTicks = 0f;
    }
  }

  private float resolvePlaybackSpeed(Unit.Pose pose) {
    return switch (pose) {
      case IDLE -> IDLE_SPEED;
      case MOVING -> unit.getMetersPerSecond();
      case ACTING, CASTING -> {
        float duration = unit.getActionDuration();
        yield duration > 0f ? 1f / duration : 0f;
      }
      case DYING -> 0f;
    };
  }

  private static UnitAnimation toAnimation(Unit.Pose pose) {
    return switch (pose) {
      case IDLE -> UnitAnimation.IDLING;
      case MOVING -> UnitAnimation.MOVING;
      case ACTING -> UnitAnimation.THROWING;
      case DYING -> UnitAnimation.DYING;
      case CASTING -> UnitAnimation.MAGIC;
    };
  }

  @Override
  public int getAnimation() {
    syncPose();
    return toAnimation(lastPose).ordinal();
  }

  @Override
  public float getAnimationTicks() {
    syncPose();
    return animTicks;
  }

  float getDeathOffsetZ() {
    syncPose();
    if (!deathInitialized) {
      return 0f;
    }
    float sinkStart = DEATH_ANIM_SECONDS + DEATH_LYING_SECONDS;
    if (deathElapsed <= sinkStart) {
      return 0f;
    }
    float sinkFraction = Math.min(1f, (deathElapsed - sinkStart) / DEATH_SINK_SECONDS);
    return -DEATH_SINK_METERS * sinkFraction;
  }

  @Override
  float getVisualOffsetZ() {
    return super.getVisualOffsetZ() + getDeathOffsetZ();
  }

  @Override
  public void update(float dt) {
    super.update(dt);
    syncPose();
    if (unit.isDead()) {
      deathElapsed += dt;
      animTicks += dt / DEATH_ANIM_SECONDS;
    } else {
      animTicks += resolvePlaybackSpeed(lastPose) * dt;
    }
  }

  @Override
  public void visit(RenderState rs) {
    syncPose();
    super.visit(rs);
  }

  /// Evaluates and caches bone skinning matrices for the current animation and tick, or returns null if non-skeletal.
  Matrix4fc @Nullable [] getEvaluatedBones(SpriteList spriteList, int animation, float ticks) {
    int boneCount = spriteList.getBoneCount();
    if (boneCount == 0) {
      return null;
    }
    if (evaluatedBones == null || evaluatedBones.length != boneCount) {
      evaluatedBones = new Matrix4f[boneCount];
      for (int i = 0; i < boneCount; i++) {
        evaluatedBones[i] = new Matrix4f();
      }
    }
    if (animation != evaluatedAnimation || ticks != evaluatedTicks) {
      if (spriteList.evaluateSkeleton(animation, ticks, evaluatedBones)) {
        evaluatedAnimation = animation;
        evaluatedTicks = ticks;
      } else {
        return null;
      }
    }
    return evaluatedBones;
  }

  void updateStunStars(World world) {
    float timeLeft = unit.getStunTimeLeft();
    if (timeLeft > 0f) {
      boolean hasStunStar = false;
      for (Accessory acc : getAccessories()) {
        if (acc instanceof EmitterAttachedAccessory) {
          hasStunStar = true;
          break;
        }
      }
      if (!hasStunStar) {
        float velocity = (float) Math.PI / 2;
        BalancedParametricEmitter emitter =
            new BalancedParametricEmitter(
                world,
                new StunFunction(.4f, .15f),
                new Vector3f(0f, 0f, 0f),
                velocity,
                5f,
                (float) Math.PI * 2,
                (float) Math.PI * 2,
                5,
                0f,
                2f,
                Color.Linear.WHITE,
                Color.LinearDelta.ZERO,
                new Vector3f(.1f, .1f, .1f),
                new Vector3f(0f, 0f, 0f),
                timeLeft,
                GL11.GL_SRC_ALPHA,
                GL11.GL_ONE_MINUS_SRC_ALPHA,
                starTextures);

        float mountOffset = unit.getMountOffset();
        var stunOffset = EntityVisualMetrics.unit(unit).stunOffset();
        var offset = new Vector3f(stunOffset.x(), stunOffset.y(), stunOffset.z() + mountOffset);
        addAccessory(new EmitterAttachedAccessory(emitter, offset));
      }
    } else {
      removeAccessoriesIf(acc -> acc instanceof EmitterAttachedAccessory);
    }
  }
}
