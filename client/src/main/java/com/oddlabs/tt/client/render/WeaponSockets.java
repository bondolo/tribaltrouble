package com.oddlabs.tt.client.render;

import com.oddlabs.tt.engine.render.SpriteList;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/// Shared socket attachment names and legacy fallback weapon offsets for unit weapon accessories.
public final class WeaponSockets {
  static final String SOCKET_WEAPON_CARRY = "socket_weapon_carry";
  static final String SOCKET_WEAPON_HAND = "socket_weapon_hand";
  static final String SOCKET_PROP1 = "Prop1";
  static final String SOCKET_HAND = "R Hand";

  static final Matrix4fc VIKING_AXE_LOCAL =
      new Matrix4f()
          .set(
              -0.000430f,
              -0.969786f,
              0.000022f,
              0.000000f,
              0.897271f,
              0.025162f,
              0.000004f,
              0.000000f,
              -0.003478f,
              0.067121f,
              0.999997f,
              0.000000f,
              0.029143f,
              -0.393509f,
              0.923507f,
              1.000000f);

  static final Matrix4fc VIKING_AXE_HAND_LOCAL =
      new Matrix4f()
          .set(
              0.965589f,
              0.089989f,
              -0.005100f,
              0.000000f,
              -0.106651f,
              0.877709f,
              0.154857f,
              0.000000f,
              -0.045330f,
              -0.180879f,
              0.984754f,
              0.000000f,
              0.598164f,
              -0.031971f,
              0.672150f,
              1.000000f);

  static final Matrix4fc NATIVE_SPEAR_LOCAL =
      new Matrix4f()
          .set(
              -0.019580f,
              0.010967f,
              0.999797f,
              0.000000f,
              0.038799f,
              0.997411f,
              -0.000292f,
              0.000000f,
              -0.999036f,
              0.038902f,
              -0.019998f,
              0.000000f,
              -0.010216f,
              0.027513f,
              2.050380f,
              1.000000f);

  private WeaponSockets() {}

  /// Computes the parent-model-space weapon transform for `parentSprite` at the given animation clip and tick, writing
  /// it to `dest` and returning `false` if no usable weapon socket or fallback bone exists.
  ///
  /// Prefers explicit `socket_weapon_hand` / `socket_weapon_carry` scene-graph nodes (authored directly in glTF 2.0
  /// with identity weapon attachment) and falls back to `"R Hand"` / `"Prop1"` with legacy 2005 grip matrices only for
  /// unmigrated `.binsprite` models.
  public static boolean computeWeaponTransform(
      SpriteList parentSprite, int animIndex, float animTicks, boolean isViking, boolean isAttackAnim, Matrix4f dest) {
    int animCount = parentSprite.getAnimationNames().length;
    int clampedAnim = animCount > 0 ? Math.clamp(animIndex, 0, animCount - 1) : 0;

    if (isViking && isAttackAnim) {
      if (parentSprite.getSocketTransform(SOCKET_WEAPON_HAND, clampedAnim, animTicks, dest)) {
        return true;
      }
      if (parentSprite.getSocketTransform(SOCKET_HAND, clampedAnim, animTicks, dest)) {
        dest.mul(VIKING_AXE_HAND_LOCAL);
        return true;
      }
    }

    if (parentSprite.getSocketTransform(SOCKET_WEAPON_CARRY, clampedAnim, animTicks, dest)) {
      return true;
    }
    if (parentSprite.getSocketTransform(SOCKET_PROP1, clampedAnim, animTicks, dest)) {
      dest.mul(isViking ? VIKING_AXE_LOCAL : NATIVE_SPEAR_LOCAL);
      return true;
    }
    return false;
  }
}
