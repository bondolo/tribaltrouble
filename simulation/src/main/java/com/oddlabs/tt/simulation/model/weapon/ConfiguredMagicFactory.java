package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.Unit;

/// Single magic factory implementation backed by validated {@link MagicCastTiming} and a spell launcher.
final class ConfiguredMagicFactory implements MagicFactory {
  @FunctionalInterface
  private interface SpellLauncher {
    Magic launch(Unit src);
  }

  private final MagicCastTiming timing;
  private final float hitRadius;
  private final SpellLauncher launcher;

  private ConfiguredMagicFactory(MagicCastTiming timing, float hitRadius, SpellLauncher launcher) {
    this.timing = timing;
    this.hitRadius = hitRadius;
    this.launcher = launcher;
  }

  static MagicFactory stun(MagicCastTiming timing, float hitRadius, float stunTimeClosest, float stunTimeFarthest) {
    requirePositiveFinite(hitRadius, "hitRadius");
    requirePositiveFinite(stunTimeClosest, "stunTimeClosest");
    requirePositiveFinite(stunTimeFarthest, "stunTimeFarthest");
    if (stunTimeClosest < stunTimeFarthest) {
      throw new IllegalArgumentException(
          "stunTimeClosest (" + stunTimeClosest + ") must be >= stunTimeFarthest (" + stunTimeFarthest + ")");
    }
    return new ConfiguredMagicFactory(
        timing,
        hitRadius,
        src ->
            new Stun(
                timing.offsetX(),
                timing.offsetY(),
                timing.offsetZ(),
                hitRadius,
                stunTimeClosest,
                stunTimeFarthest,
                src));
  }

  static MagicFactory sonicBlast(
      MagicCastTiming timing,
      float hitRadius,
      float hitChanceClosest,
      float hitChanceFarthest,
      int damageClosest,
      int damageFarthest,
      float seconds) {
    requirePositiveFinite(hitRadius, "hitRadius");
    requirePositiveFinite(hitChanceClosest, "hitChanceClosest");
    requirePositiveFinite(hitChanceFarthest, "hitChanceFarthest");
    if (hitChanceClosest < hitChanceFarthest) {
      throw new IllegalArgumentException(
          "hitChanceClosest (" + hitChanceClosest + ") must be >= hitChanceFarthest (" + hitChanceFarthest + ")");
    }
    requirePositive(damageFarthest, "damageFarthest");
    if (damageClosest < damageFarthest) {
      throw new IllegalArgumentException(
          "damageClosest (" + damageClosest + ") must be >= damageFarthest (" + damageFarthest + ")");
    }
    requirePositiveFinite(seconds, "seconds");
    return new ConfiguredMagicFactory(
        timing,
        hitRadius,
        src ->
            new SonicBlast(
                timing.offsetX(),
                timing.offsetY(),
                timing.offsetZ(),
                hitRadius,
                hitChanceClosest,
                hitChanceFarthest,
                damageClosest,
                damageFarthest,
                seconds,
                src));
  }

  static MagicFactory poisonFog(
      MagicCastTiming timing, float hitRadius, float hitChance, float interval, float duration, int damage) {
    requirePositiveFinite(hitRadius, "hitRadius");
    requirePositiveFinite(hitChance, "hitChance");
    requirePositiveFinite(interval, "interval");
    requirePositiveFinite(duration, "duration");
    requirePositive(damage, "damage");
    return new ConfiguredMagicFactory(
        timing,
        hitRadius,
        src ->
            new PoisonFog(
                timing.offsetX(),
                timing.offsetY(),
                timing.offsetZ(),
                hitRadius,
                hitChance,
                interval,
                duration,
                damage,
                src));
  }

  static MagicFactory lightningCloud(
      MagicCastTiming timing,
      float secondsToLive,
      float secondsPerHit,
      float metersPerSecond,
      float hitChance,
      int damage,
      float height) {
    requirePositiveFinite(secondsToLive, "secondsToLive");
    requirePositiveFinite(secondsPerHit, "secondsPerHit");
    requirePositiveFinite(metersPerSecond, "metersPerSecond");
    requirePositiveFinite(hitChance, "hitChance");
    requirePositive(damage, "damage");
    requirePositiveFinite(height, "height");
    float secondsToInit = timing.secondsPerRelease() - timing.secondsPerInit();
    return new ConfiguredMagicFactory(
        timing,
        0f,
        src ->
            new LightningCloud(
                src.getOwner().getWorld(),
                timing.offsetX(),
                timing.offsetY(),
                timing.offsetZ(),
                secondsToLive,
                secondsPerHit,
                secondsToInit,
                metersPerSecond,
                hitChance,
                damage,
                height,
                src));
  }

  private static void requirePositiveFinite(float value, String fieldName) {
    if (!Float.isFinite(value) || value <= 0f) {
      throw new IllegalArgumentException(fieldName + " must be finite and > 0, got " + value);
    }
  }

  private static void requirePositive(int value, String fieldName) {
    if (value <= 0) {
      throw new IllegalArgumentException(fieldName + " must be > 0, got " + value);
    }
  }

  @Override
  public float getHitRadius() {
    return hitRadius;
  }

  @Override
  public float getSecondsPerAnim() {
    return timing.secondsPerAnim();
  }

  @Override
  public float getSecondsPerInit() {
    return timing.secondsPerInit();
  }

  @Override
  public float getSecondsPerRelease() {
    return timing.secondsPerRelease();
  }

  @Override
  public Magic execute(Unit src) {
    return launcher.launch(src);
  }
}
