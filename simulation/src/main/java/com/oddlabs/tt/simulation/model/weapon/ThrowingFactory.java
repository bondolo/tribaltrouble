package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.WeaponTier;

/// Factory creating data-driven {@link ThrowingWeapon} projectiles from a {@link ThrowingWeaponSpec}.
final class ThrowingFactory extends WeaponFactory {
  private final ThrowingMotion motion;
  private final ThrowingWeaponSpec spec;

  ThrowingFactory(ThrowingMotion motion, ThrowingWeaponSpec spec, float hitChance, float range, float releaseRatio) {
    super(hitChance, range, releaseRatio);
    this.motion = motion;
    this.spec = spec;
  }

  ThrowingMotion getMotion() {
    return motion;
  }

  ThrowingWeaponSpec getSpec() {
    return spec;
  }

  @Override
  protected void doAttack(boolean hit, Unit src, Selectable<?> target) {
    switch (motion) {
      case ROTATING -> new RotatingThrowingWeapon(hit, src, target, spec);
      case DIRECTED -> new DirectedThrowingWeapon(hit, src, target, spec);
    }
  }

  @Override
  public WeaponTier getTier() {
    return spec.tier();
  }
}
