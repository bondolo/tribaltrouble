package com.oddlabs.tt.simulation.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.TribeData;
import com.oddlabs.tt.simulation.model.TribeInfo;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.tt.simulation.pathfinder.UnitGrid;
import com.oddlabs.tt.simulation.player.Player;
import java.io.IOException;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for weapon specs, bounce speed overrides, and configured magic execution.
@NullMarked
final class WeaponAndMagicSpecTest {

  private static void assertFloatBits(float expected, float actual) {
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  private static Unit spawnUnit(Player owner, int gridX, int gridY, UnitType unitType) {
    return new Unit(
        owner,
        UnitGrid.coordinateFromGrid(gridX),
        UnitGrid.coordinateFromGrid(gridY),
        null,
        owner.getTribeInfo().getUnitTemplate(unitType));
  }

  @Test
  void bounceSpecValidatesBounds() {
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(0, 0.5f, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(-1, 0.5f, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 0f, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, -0.1f, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 1.1f, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, Float.NaN, null));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 0.5f, 0f));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 0.5f, -1f));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 0.5f, Float.NaN));
    assertThrows(IllegalArgumentException.class, () -> new BounceSpec(3, 0.5f, Float.POSITIVE_INFINITY));

    BounceSpec withoutOverride = new BounceSpec(3, 0.5f, null);
    assertEquals(3, withoutOverride.scanRadius());
    assertFloatBits(0.5f, withoutOverride.bounceChance());
    assertNull(withoutOverride.bouncingMetersPerSecond());

    BounceSpec withOverride = new BounceSpec(3, 1.0f, 10f);
    assertFloatBits(10f, withOverride.bouncingMetersPerSecond());
  }

  @Test
  void throwingWeaponSpecValidatesBounds() {
    assertThrows(IllegalArgumentException.class, () -> new ThrowingWeaponSpec(WeaponTier.ROCK, 0, 0f, 0f, 0f, null));
    assertThrows(IllegalArgumentException.class, () -> new ThrowingWeaponSpec(WeaponTier.ROCK, -2, 0f, 0f, 0f, null));
    assertThrows(
        IllegalArgumentException.class, () -> new ThrowingWeaponSpec(WeaponTier.ROCK, 1, Float.NaN, 0f, 0f, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ThrowingWeaponSpec(WeaponTier.ROCK, 1, 0f, Float.POSITIVE_INFINITY, 0f, null));
    assertThrows(
        IllegalArgumentException.class, () -> new ThrowingWeaponSpec(WeaponTier.ROCK, 1, 0f, 0f, Float.NaN, null));

    ThrowingWeaponSpec spec = new ThrowingWeaponSpec(WeaponTier.IRON, 2, 1.25f, -0.35f, 1.9f, null);
    assertEquals(WeaponTier.IRON, spec.tier());
    assertEquals(2, spec.damage());
    assertFloatBits(1.25f, spec.offsetX());
    assertFloatBits(-0.35f, spec.offsetY());
    assertFloatBits(1.9f, spec.offsetZ());
    assertNull(spec.bounce());
  }

  @Test
  void weaponFactoryValidatesBounds() {
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0f, 0f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(-0.1f, 0f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(1.1f, 0f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(Float.NaN, 0f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, -1f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, Float.NaN, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, Float.POSITIVE_INFINITY, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, 0f, -0.1f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, 0f, 1.1f));
    assertThrows(IllegalArgumentException.class, () -> WeaponFactory.instantHit(0.5f, 0f, Float.NaN));

    ThrowingWeaponSpec spec = new ThrowingWeaponSpec(WeaponTier.ROCK, 1, 0f, 0f, 0f, null);
    assertThrows(
        IllegalArgumentException.class, () -> WeaponFactory.throwing(ThrowingMotion.DIRECTED, spec, 0f, 6f, 0.5f));
    assertThrows(
        IllegalArgumentException.class, () -> WeaponFactory.throwing(ThrowingMotion.DIRECTED, spec, 0.5f, -0.5f, 0.5f));
    assertThrows(
        IllegalArgumentException.class, () -> WeaponFactory.throwing(ThrowingMotion.DIRECTED, spec, 0.5f, 6f, 1.5f));

    WeaponFactory zeroRelease = WeaponFactory.instantHit(1f, 0f, 0f);
    assertFloatBits(0f, zeroRelease.getRange());
    assertFloatBits(0f, zeroRelease.getReleaseRatio());
    WeaponFactory fullRelease = WeaponFactory.throwing(ThrowingMotion.ROTATING, spec, 1f, 0f, 1f);
    assertFloatBits(1f, fullRelease.getReleaseRatio());
  }

  @Test
  void magicCastTimingValidatesBounds() {
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(Float.NaN, 0f, 0f, 5f, 0.2f, 0.5f));
    assertThrows(
        IllegalArgumentException.class, () -> new MagicCastTiming(0f, Float.POSITIVE_INFINITY, 0f, 5f, 0.2f, 0.5f));
    assertThrows(
        IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, Float.NEGATIVE_INFINITY, 5f, 0.2f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, 0f, 0f, 0.2f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, 0f, Float.NaN, 0.2f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, 0f, 5f, -0.1f, 0.5f));
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, 0f, 5f, 0.2f, 1.1f));
    assertThrows(IllegalArgumentException.class, () -> new MagicCastTiming(0f, 0f, 0f, 5f, 0.6f, 0.5f));

    MagicCastTiming timing = new MagicCastTiming(1f, 2f, 3f, 5f, 80f / 224f, 163f / 224f);
    assertFloatBits((80f / 224f) * 5f, timing.secondsPerInit());
    assertFloatBits((163f / 224f) * 5f, timing.secondsPerRelease());
  }

  @Test
  void magicFactoryRejectsInvalidSpellParameters() {
    MagicCastTiming timing = new MagicCastTiming(0f, 0f, 0f, 5f, 0.2f, 0.5f);

    assertThrows(IllegalArgumentException.class, () -> MagicFactory.stun(timing, 0f, 30f, 10f));
    assertThrows(IllegalArgumentException.class, () -> MagicFactory.stun(timing, 36f, 5f, 10f));

    assertThrows(IllegalArgumentException.class, () -> MagicFactory.sonicBlast(timing, 36f, 1f, 2f, 150, 30, 0.8f));
    assertThrows(IllegalArgumentException.class, () -> MagicFactory.sonicBlast(timing, 36f, 17f, 2f, 10, 30, 0.8f));
    assertThrows(IllegalArgumentException.class, () -> MagicFactory.sonicBlast(timing, 36f, 17f, 2f, 150, 0, 0.8f));
    assertThrows(
        IllegalArgumentException.class, () -> MagicFactory.sonicBlast(timing, 36f, 17f, 2f, 150, 30, Float.NaN));

    assertThrows(IllegalArgumentException.class, () -> MagicFactory.poisonFog(timing, 26f, 0.5f, 0f, 20f, 10));
    assertThrows(IllegalArgumentException.class, () -> MagicFactory.poisonFog(timing, 26f, 0.5f, 2f, 20f, 0));

    assertThrows(IllegalArgumentException.class, () -> MagicFactory.lightningCloud(timing, 0f, 1f, 8f, 1f, 30, 18f));
    assertThrows(IllegalArgumentException.class, () -> MagicFactory.lightningCloud(timing, 22f, 1f, 8f, 1f, 0, 18f));
    assertThrows(
        IllegalArgumentException.class,
        () -> MagicFactory.lightningCloud(timing, 22f, 1f, 8f, 1f, 30, Float.POSITIVE_INFINITY));
  }

  @Test
  void packagedThrowingFactoriesMatchMotionAndBounceSpecs() throws IOException {
    TribeData tribeData = SimulationData.load().tribeData();
    for (UnitType warriorType : List.of(UnitType.WARRIOR_ROCK, UnitType.WARRIOR_IRON, UnitType.WARRIOR_RUBBER)) {
      ThrowingFactory nativeFactory =
          assertInstanceOf(
              ThrowingFactory.class,
              tribeData.getTribeInfo(Tribe.NATIVES).getUnitTemplate(warriorType).getWeaponFactory());
      assertEquals(ThrowingMotion.DIRECTED, nativeFactory.getMotion());

      ThrowingFactory vikingFactory =
          assertInstanceOf(
              ThrowingFactory.class,
              tribeData.getTribeInfo(Tribe.VIKINGS).getUnitTemplate(warriorType).getWeaponFactory());
      assertEquals(ThrowingMotion.ROTATING, vikingFactory.getMotion());
    }

    ThrowingFactory vikingRubber =
        assertInstanceOf(
            ThrowingFactory.class,
            tribeData.getTribeInfo(Tribe.VIKINGS).getUnitTemplate(UnitType.WARRIOR_RUBBER).getWeaponFactory());
    BounceSpec vikingBounce = vikingRubber.getSpec().bounce();
    assertNotNull(vikingBounce);
    assertEquals(3, vikingBounce.scanRadius());
    assertFloatBits(0.5f, vikingBounce.bounceChance());
    assertFloatBits(10f, vikingBounce.bouncingMetersPerSecond());
    assertEquals(2, vikingRubber.getSpec().damage());

    ThrowingFactory nativeRubber =
        assertInstanceOf(
            ThrowingFactory.class,
            tribeData.getTribeInfo(Tribe.NATIVES).getUnitTemplate(UnitType.WARRIOR_RUBBER).getWeaponFactory());
    BounceSpec nativeBounce = nativeRubber.getSpec().bounce();
    assertNotNull(nativeBounce);
    assertEquals(3, nativeBounce.scanRadius());
    assertFloatBits(0.5f, nativeBounce.bounceChance());
    assertNull(nativeBounce.bouncingMetersPerSecond());
    assertEquals(2, nativeRubber.getSpec().damage());
  }

  @Test
  void configuredMagicFactoryExecutesAllFourSpellTypes() {
    World world = TestWorlds.flatTwoPlayer(64);
    Player vikingPlayer = world.getPlayers().getFirst();
    Player nativePlayer = world.getPlayers().get(1);
    TribeInfo vikings = vikingPlayer.getTribeInfo();
    TribeInfo natives = nativePlayer.getTribeInfo();

    Unit vikingChieftain = spawnUnit(vikingPlayer, 10, 10, UnitType.CHIEFTAIN);
    Unit nativeChieftain = spawnUnit(nativePlayer, 20, 20, UnitType.CHIEFTAIN);
    Stun stun = null;
    SonicBlast sonicBlast = null;
    PoisonFog poisonFog = null;
    LightningCloud lightningCloud = null;
    try {
      stun = assertInstanceOf(Stun.class, vikings.getMagicFactory(MagicType.STUN).execute(vikingChieftain));
      sonicBlast =
          assertInstanceOf(SonicBlast.class, vikings.getMagicFactory(MagicType.SONIC_BLAST).execute(vikingChieftain));
      assertFloatBits(36f, sonicBlast.getHitRadius());
      assertFloatBits(0.8f, sonicBlast.getSeconds());

      poisonFog =
          assertInstanceOf(PoisonFog.class, natives.getMagicFactory(MagicType.POISON_FOG).execute(nativeChieftain));
      assertFloatBits(26f, poisonFog.getHitRadius());
      assertFloatBits(0.55f, poisonFog.getCloudOffsetZ());

      lightningCloud =
          assertInstanceOf(
              LightningCloud.class, natives.getMagicFactory(MagicType.LIGHTNING_CLOUD).execute(nativeChieftain));
      assertFloatBits(22f, lightningCloud.getSecondsToLive());
      assertFloatBits(18f, lightningCloud.getCloudHeight());
      assertFloatBits((163f / 224f) * 5f - (80f / 224f) * 5f, lightningCloud.getSecondsToInit());
    } finally {
      if (stun != null) stun.remove();
      if (sonicBlast != null) sonicBlast.remove();
      if (poisonFog != null) poisonFog.remove();
      if (lightningCloud != null) lightningCloud.remove();
      if (!vikingChieftain.isDead()) vikingChieftain.remove();
      if (!nativeChieftain.isDead()) nativeChieftain.remove();
    }
  }

  @Test
  void throwingWeaponBounceSpeedUsesBounceOverrideWhenPresent() {
    World world = TestWorlds.flatTwoPlayer(64);
    Player vikingPlayer = world.getPlayers().getFirst();
    Player nativePlayer = world.getPlayers().get(1);

    // 1. Bounce override present (10 m/s) replaces tier speed (30 m/s) after impact bounce
    Unit attacker = spawnUnit(vikingPlayer, 10, 10, UnitType.WARRIOR_RUBBER);
    Unit firstTarget = spawnUnit(nativePlayer, 14, 10, UnitType.WARRIOR_ROCK);
    Unit secondTarget = spawnUnit(nativePlayer, 15, 10, UnitType.WARRIOR_ROCK);
    RotatingThrowingWeapon overrideWeapon = null;
    try {
      ThrowingWeaponSpec overrideSpec =
          new ThrowingWeaponSpec(WeaponTier.RUBBER, 2, 0.46f, 0.02f, 1.44f, new BounceSpec(3, 1.0f, 10f));
      overrideWeapon = new RotatingThrowingWeapon(true, attacker, firstTarget, overrideSpec);
      float rubberSpeed = world.getRules().weaponTier(WeaponTier.RUBBER).flightMetersPerSecond();
      assertFloatBits(rubberSpeed, overrideWeapon.getMetersPerSecond());

      overrideWeapon.animate(overrideWeapon.getTimeLimit() + 0.01f);
      overrideWeapon.animate(0.01f);
      assertFloatBits(0f, overrideWeapon.getTime());
      assertFloatBits(10f, overrideWeapon.getMetersPerSecond());
    } finally {
      if (overrideWeapon != null) overrideWeapon.remove();
      if (!attacker.isDead()) attacker.remove();
      if (!firstTarget.isDead()) firstTarget.remove();
      if (!secondTarget.isDead()) secondTarget.remove();
    }

    // 2. No bounce speed override retains tier speed (30 m/s) after impact bounce
    Unit nativeAttacker = spawnUnit(nativePlayer, 30, 30, UnitType.WARRIOR_RUBBER);
    Unit vikingFirst = spawnUnit(vikingPlayer, 34, 30, UnitType.WARRIOR_ROCK);
    Unit vikingSecond = spawnUnit(vikingPlayer, 35, 30, UnitType.WARRIOR_ROCK);
    DirectedThrowingWeapon defaultSpeedWeapon = null;
    try {
      ThrowingWeaponSpec defaultSpeedSpec =
          new ThrowingWeaponSpec(WeaponTier.RUBBER, 2, 1.25f, -0.35f, 1.9f, new BounceSpec(3, 1.0f, null));
      defaultSpeedWeapon = new DirectedThrowingWeapon(true, nativeAttacker, vikingFirst, defaultSpeedSpec);
      float rubberSpeed = world.getRules().weaponTier(WeaponTier.RUBBER).flightMetersPerSecond();
      assertFloatBits(rubberSpeed, defaultSpeedWeapon.getMetersPerSecond());

      defaultSpeedWeapon.animate(defaultSpeedWeapon.getTimeLimit() + 0.01f);
      defaultSpeedWeapon.animate(0.01f);
      assertFloatBits(0f, defaultSpeedWeapon.getTime());
      assertFloatBits(rubberSpeed, defaultSpeedWeapon.getMetersPerSecond());
    } finally {
      if (defaultSpeedWeapon != null) defaultSpeedWeapon.remove();
      if (!nativeAttacker.isDead()) nativeAttacker.remove();
      if (!vikingFirst.isDead()) vikingFirst.remove();
      if (!vikingSecond.isDead()) vikingSecond.remove();
    }
  }
}
