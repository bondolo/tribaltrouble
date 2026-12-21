package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.simulation.model.Unit;

/// Factory creating castable magic effect instances and exposing cast animation timings.
public interface MagicFactory {
  float getHitRadius();

  float getSecondsPerAnim();

  float getSecondsPerInit();

  float getSecondsPerRelease();

  Magic execute(Unit src);

  /// Creates a factory for the Stun spell with validated cast timing and duration bounds.
  static MagicFactory stun(MagicCastTiming timing, float hitRadius, float stunTimeClosest, float stunTimeFarthest) {
    return ConfiguredMagicFactory.stun(timing, hitRadius, stunTimeClosest, stunTimeFarthest);
  }

  /// Creates a factory for the Sonic Blast spell with validated cast timing, hit-chance, and damage bounds.
  static MagicFactory sonicBlast(
      MagicCastTiming timing,
      float hitRadius,
      float hitChanceClosest,
      float hitChanceFarthest,
      int damageClosest,
      int damageFarthest,
      float seconds) {
    return ConfiguredMagicFactory.sonicBlast(
        timing, hitRadius, hitChanceClosest, hitChanceFarthest, damageClosest, damageFarthest, seconds);
  }

  /// Creates a factory for the Poison Fog spell with validated cast timing and periodic damage parameters.
  static MagicFactory poisonFog(
      MagicCastTiming timing, float hitRadius, float hitChance, float interval, float duration, int damage) {
    return ConfiguredMagicFactory.poisonFog(timing, hitRadius, hitChance, interval, duration, damage);
  }

  /// Creates a factory for the Lightning Cloud spell with validated cast timing and cloud flight parameters.
  static MagicFactory lightningCloud(
      MagicCastTiming timing,
      float secondsToLive,
      float secondsPerHit,
      float metersPerSecond,
      float hitChance,
      int damage,
      float height) {
    return ConfiguredMagicFactory.lightningCloud(
        timing, secondsToLive, secondsPerHit, metersPerSecond, hitChance, damage, height);
  }
}
