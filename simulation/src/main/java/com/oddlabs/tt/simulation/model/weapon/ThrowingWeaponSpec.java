package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.WeaponTier;
import org.jspecify.annotations.Nullable;

/// Immutable parameters describing a thrown weapon projectile.
public record ThrowingWeaponSpec(
    WeaponTier tier, int damage, float offsetX, float offsetY, float offsetZ, @Nullable BounceSpec bounce) {
  public ThrowingWeaponSpec {
    if (damage <= 0) {
      throw new IllegalArgumentException("damage must be > 0, got " + damage);
    }
    if (!Float.isFinite(offsetX) || !Float.isFinite(offsetY) || !Float.isFinite(offsetZ)) {
      throw new IllegalArgumentException(
          "offsets must be finite, got [" + offsetX + ", " + offsetY + ", " + offsetZ + "]");
    }
  }
}
