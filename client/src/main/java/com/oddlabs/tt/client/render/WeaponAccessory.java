package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.ModelState;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.StaticAccessory;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.WeaponTier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/// Socket-attached weapon accessory for units holding throwing weapons.
final class WeaponAccessory implements StaticAccessory {
  private static final float NATIVE_SPEAR_GRIP_OFFSET_X = 1.04f;
  private static final float NATIVE_SPEAR_LATERAL_OFFSET_Z = -0.137f;
  private static final Vector3fc PITCH_AXIS = new Vector3f(-0.0348f, -0.2590f, -0.9652f);
  private static final float NATIVE_SPEAR_BASE_PITCH = (float) Math.toRadians(6.7f);
  private static final float NATIVE_SPEAR_PRE_RELEASE_START = 0.41f;
  private static final float DEFAULT_SPEAR_LAUNCH_PITCH = (float) Math.toRadians(22.0f);
  private static final float SPEAR_SPAWN_OFFSET_X = 1.25f;
  private static final float SPEAR_SPAWN_OFFSET_Y = -0.35f;
  private static final float SPEAR_SPAWN_OFFSET_Z = 1.90f;
  private static final float SPEAR_EFFECTIVE_GRAVITY = 3.0f * 9.82f * 1.05f * 1.05f;

  private final Unit unit;
  private final UnitVisualModel visualModel;
  private final @Nullable SpriteKey weaponSprite;
  private final boolean isViking;
  private final Matrix4f socketTransform = new Matrix4f();

  WeaponAccessory(Unit unit, UnitVisualModel visualModel, @Nullable SpriteKey weaponSprite) {
    this.unit = unit;
    this.visualModel = visualModel;
    this.weaponSprite = weaponSprite;
    this.isViking = unit.getTribe() == Tribe.VIKINGS;
  }

  @Override
  public @Nullable SpriteKey getSpriteRenderer() {
    return weaponSprite;
  }

  @Override
  public boolean isVisible(Model parent, CameraState camera) {
    if (!unit.isRegistered() || unit.isDead()) {
      return false;
    }
    if (unit.getAttackTarget() != null) {
      return !unit.isAttackWeaponReleased();
    }
    if (UnitAnimation.THROWING.clipName().equals(visualModel.getAnimationName())) {
      return visualModel.getAnimationTicks() < unit.getWeaponFactory().getReleaseRatio();
    }
    return true;
  }

  @Override
  public boolean isExpired() {
    return !unit.isRegistered();
  }

  private float getSpearMetersPerSecond() {
    WeaponTier tier = unit.getTemplate().getUnitType().getWeaponTier();
    return unit.getRules().weaponTier(tier != null ? tier : WeaponTier.ROCK).flightMetersPerSecond();
  }

  private float computeSpearTargetPitch() {
    Selectable<?> target = unit.getAttackTarget();
    if (target != null) {
      float startX =
          unit.getPositionX()
              + SPEAR_SPAWN_OFFSET_X * unit.getDirectionX()
              - SPEAR_SPAWN_OFFSET_Y * unit.getDirectionY();
      float startY =
          unit.getPositionY()
              + SPEAR_SPAWN_OFFSET_X * unit.getDirectionY()
              + SPEAR_SPAWN_OFFSET_Y * unit.getDirectionX();
      float dx = target.getPositionX() - startX;
      float dy = target.getPositionY() - startY;
      float len = (float) Math.hypot(dx, dy);
      float mps = getSpearMetersPerSecond();
      float totalTime = mps > 0f ? len / mps : 0f;
      float destZ = target.getPositionZ() + target.getHitOffsetZ();
      float startZ = unit.getPositionZ() + SPEAR_SPAWN_OFFSET_Z;
      float baselineVz = totalTime > 0f ? (destZ - startZ) / totalTime : 0f;
      float loftVz = 0.5f * SPEAR_EFFECTIVE_GRAVITY * totalTime;
      return (float) Math.atan2(baselineVz + loftVz, mps);
    }
    return DEFAULT_SPEAR_LAUNCH_PITCH;
  }

  @Override
  public void getRelativeTransform(Matrix4f dest, ModelState<?> parentState) {
    SpriteList spriteList = parentState.getSpriteList();
    if (spriteList == null) {
      return;
    }

    String animName = parentState.getAnimationName();
    int animIndex = spriteList.resolveAnimationIndex(animName, parentState.getAnimation());
    float ticks = parentState.getAnimationTicks();
    boolean isThrowing =
        animName != null
            ? UnitAnimation.THROWING.clipName().equals(animName)
            : parentState.getAnimation() == UnitAnimation.THROWING.ordinal();

    if (!WeaponSockets.computeWeaponTransform(spriteList, animIndex, ticks, isViking, isThrowing, socketTransform)) {
      return;
    }

    if (!isViking && isThrowing) {
      float releaseRatio = unit.getWeaponFactory().getReleaseRatio();
      if (ticks >= NATIVE_SPEAR_PRE_RELEASE_START && releaseRatio > NATIVE_SPEAR_PRE_RELEASE_START) {
        float progress =
            Math.clamp(
                (ticks - NATIVE_SPEAR_PRE_RELEASE_START) / (releaseRatio - NATIVE_SPEAR_PRE_RELEASE_START), 0f, 1f);
        float targetPitch = computeSpearTargetPitch();
        float pitchDiff = targetPitch - NATIVE_SPEAR_BASE_PITCH;
        float pitchAdjustment = progress * pitchDiff;
        socketTransform
            .translate(-NATIVE_SPEAR_GRIP_OFFSET_X, 0f, 0f)
            .rotate(-pitchAdjustment, PITCH_AXIS)
            .translate(NATIVE_SPEAR_GRIP_OFFSET_X, 0f, progress * NATIVE_SPEAR_LATERAL_OFFSET_Z);
      }
    }

    dest.mul(socketTransform);
  }
}
