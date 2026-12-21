package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;

/// Thrown projectile weapon that rotates around its lateral axis in flight (e.g., axes).
public final class RotatingThrowingWeapon extends ThrowingWeapon {
  RotatingThrowingWeapon(boolean hit, Unit src, Selectable<?> target, ThrowingWeaponSpec spec) {
    super(hit, src, target, spec);
  }
}
