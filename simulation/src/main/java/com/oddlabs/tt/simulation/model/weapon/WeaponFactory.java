package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Target;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.WeaponTier;
import org.jspecify.annotations.Nullable;

public abstract sealed class WeaponFactory permits InstantHitFactory, ThrowingFactory {
  private static final float TERRAIN_MAX_BONUS = .25f;
  private static final float TERRAIN_BONUS_PER_HEIGHT = TERRAIN_MAX_BONUS / 20f;

  private final float hit_chance;
  private final float range;
  private final float release_ratio;

  protected WeaponFactory(float hit_chance, float range, float release_ratio) {
    if (!Float.isFinite(hit_chance) || hit_chance <= 0f || hit_chance > 1f) {
      throw new IllegalArgumentException("hit_chance must be finite and in (0, 1], got " + hit_chance);
    }
    if (!Float.isFinite(range) || range < 0f) {
      throw new IllegalArgumentException("range must be finite and >= 0, got " + range);
    }
    if (!Float.isFinite(release_ratio) || release_ratio < 0f || release_ratio > 1f) {
      throw new IllegalArgumentException("release_ratio must be finite and in [0, 1], got " + release_ratio);
    }
    this.hit_chance = hit_chance;
    this.range = range;
    this.release_ratio = release_ratio;
  }

  public final float getSecondsPerRelease(float anim_per_second) {
    return release_ratio / anim_per_second;
  }

  public final float getRange() {
    return range;
  }

  public final float getReleaseRatio() {
    return release_ratio;
  }

  private static float computeTerrainBonus(HeightMap heightmap, Target src, Target dst) {
    float src_z = heightmap.getNearestHeight(src.getPositionX(), src.getPositionY());
    float dst_z = heightmap.getNearestHeight(dst.getPositionX(), dst.getPositionY());
    float bonus = (src_z - dst_z) * TERRAIN_BONUS_PER_HEIGHT;
    bonus = Math.clamp(bonus, -TERRAIN_MAX_BONUS, TERRAIN_MAX_BONUS);
    return bonus;
  }

  public final void attack(Unit src, Selectable<?> target, float factor) {
    /* GAMEPLAY: Terrain bonus, according to who is positioned highest */
    float terrain_bonus = computeTerrainBonus(src.getOwner().getWorld().getHeightMap(), src, target);
    float difficulty_bonus = src.getOwner().getHitBonus();
    boolean hit =
        target.getOwner().getWorld().getRandom().nextFloat()
            < factor * (difficulty_bonus + terrain_bonus + hit_chance) * (1 - target.getDefenseChance());
    doAttack(hit, src, target);
  }

  public final void attack(Unit src, Selectable<?> target) {
    attack(src, target, 1f);
  }

  protected abstract void doAttack(boolean hit, Unit src, Selectable<?> target);

  public abstract @Nullable WeaponTier getTier();

  /// Creates an immediate melee/hitscan weapon factory with validated parameters.
  public static WeaponFactory instantHit(float hitChance, float range, float releaseRatio) {
    return new InstantHitFactory(hitChance, range, releaseRatio);
  }

  /// Creates a thrown projectile weapon factory with validated parameters.
  public static WeaponFactory throwing(
      ThrowingMotion motion, ThrowingWeaponSpec spec, float hitChance, float range, float releaseRatio) {
    return new ThrowingFactory(motion, spec, hitChance, range, releaseRatio);
  }
}
