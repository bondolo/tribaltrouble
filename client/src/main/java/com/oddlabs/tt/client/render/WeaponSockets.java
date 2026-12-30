package com.oddlabs.tt.client.render;

import com.oddlabs.tt.engine.render.SpriteList;
import org.joml.Matrix4f;

/// Shared glTF 2.0 socket attachment names for unit weapon accessories.
public final class WeaponSockets {
  static final String SOCKET_WEAPON_CARRY = "socket_weapon_carry";
  static final String SOCKET_WEAPON_HAND = "socket_weapon_hand";

  private WeaponSockets() {}

  /// Computes the parent-model-space weapon transform for `parentSprite` at the given animation clip and tick, writing
  /// it to `dest` and returning `false` if the required weapon socket node is absent.
  public static boolean computeWeaponTransform(
      SpriteList parentSprite, int animIndex, float animTicks, boolean isViking, boolean isAttackAnim, Matrix4f dest) {
    int animCount = parentSprite.getAnimationNames().length;
    int clampedAnim = animCount > 0 ? Math.clamp(animIndex, 0, animCount - 1) : 0;

    if (isViking && isAttackAnim && parentSprite.getSocketTransform(SOCKET_WEAPON_HAND, clampedAnim, animTicks, dest)) {
      return true;
    }
    return parentSprite.getSocketTransform(SOCKET_WEAPON_CARRY, clampedAnim, animTicks, dest);
  }
}
