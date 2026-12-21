package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;

/// Thrown projectile weapon that aligns along its ballistic arc in flight (e.g., spears).
public final class DirectedThrowingWeapon extends ThrowingWeapon {
  DirectedThrowingWeapon(boolean hit, Unit src, Selectable<?> target, ThrowingWeaponSpec spec) {
    super(hit, src, target, spec);
  }
}
