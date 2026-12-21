package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.util.SerdeMappers;
import io.micronaut.serde.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// Reflection-free Micronaut Serde codec and validator for {@link TribesManifest}.
final class TribesCodec {
  private static final int VEC3_LENGTH = 3;
  private static final int UNIT_HIT_OFFSET_LENGTH = 1;
  private static final int RATIO_LENGTH = 2;
  private static final Pattern LOGICAL_ID_PATTERN = Pattern.compile("^[a-z0-9_]+(/[a-z0-9_]+)+$");
  private static final ObjectMapper MAPPER = SerdeMappers.strictJsonMapper();

  private TribesCodec() {}

  /// Validates and serializes `manifest` as JSON to `out`.
  static void write(OutputStream out, TribesManifest manifest) throws IOException {
    validate(manifest, "output");
    try {
      MAPPER.writeValue(out, manifest);
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to serialize tribes manifest", e);
    }
  }

  /// Deserializes and validates a {@link TribesManifest} JSON stream from `in`.
  static TribesManifest read(InputStream in, String sourceName) throws IOException {
    TribesManifest manifest;
    try {
      manifest = MAPPER.readValue(in, TribesManifest.class);
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new IOException("Invalid tribes manifest in " + sourceName, e);
    }
    if (manifest == null) {
      throw new IOException("Tribes manifest was null in " + sourceName);
    }
    validate(manifest, sourceName);
    return manifest;
  }

  /// Validates structural, domain, and numerical invariants of `manifest`.
  static void validate(TribesManifest manifest, String sourceName) throws IOException {
    if (manifest.version() != TribesManifest.FORMAT_VERSION) {
      throw new IOException(
          "Unsupported tribes manifest version "
              + manifest.version()
              + " in "
              + sourceName
              + " (expected "
              + TribesManifest.FORMAT_VERSION
              + ")");
    }
    Map<Tribe, TribesManifest.TribeEntry> tribes = manifest.tribes();
    for (Tribe tribe : Tribe.values()) {
      TribesManifest.TribeEntry entry = tribes.get(tribe);
      if (entry == null) {
        throw new IOException("Missing tribe entry '" + tribe + "' in " + sourceName);
      }
      validateTribe(tribe, entry, sourceName);
    }
  }

  private static void validateTribe(Tribe tribe, TribesManifest.TribeEntry entry, String sourceName)
      throws IOException {
    String prefix = "Tribe '" + tribe + "' in " + sourceName + ": ";
    if (entry.nameKey().isBlank()) {
      throw new IOException(prefix + "nameKey must not be blank");
    }
    for (BuildingType buildingType : BuildingType.values()) {
      TribesManifest.BuildingEntry building = entry.buildings().get(buildingType);
      if (building == null) {
        throw new IOException(prefix + "missing building entry '" + buildingType + "'");
      }
      validateBuilding(tribe, buildingType, building, sourceName);
    }
    for (UnitType unitType : UnitType.values()) {
      TribesManifest.UnitEntry unit = entry.units().get(unitType);
      if (unit == null) {
        throw new IOException(prefix + "missing unit entry '" + unitType + "'");
      }
      validateUnit(tribe, unitType, unit, sourceName);
    }
    List<TribesManifest.MagicSpec> magics = entry.magics();
    if (magics.isEmpty()) {
      throw new IOException(prefix + "magics must not be empty");
    }
    Set<MagicType> seenMagics = EnumSet.noneOf(MagicType.class);
    for (int i = 0; i < magics.size(); i++) {
      TribesManifest.MagicSpec magic = magics.get(i);
      validateMagic(tribe, i, magic, sourceName);
      if (!seenMagics.add(magic.magicType())) {
        throw new IOException(prefix + "duplicate magic type '" + magic.magicType() + "'");
      }
    }
  }

  private static void validateBuilding(
      Tribe tribe, BuildingType type, TribesManifest.BuildingEntry entry, String sourceName) throws IOException {
    String prefix = "Building '" + tribe + "." + type + "' in " + sourceName + ": ";
    if (entry.nameKey().isBlank()) {
      throw new IOException(prefix + "nameKey must not be blank");
    }
    validateLogicalId(entry.model(), prefix);
    if (entry.placingSize() <= 0) {
      throw new IOException(prefix + "placingSize must be > 0, got " + entry.placingSize());
    }
    if (entry.maxHitPoints() <= 0) {
      throw new IOException(prefix + "maxHitPoints must be > 0, got " + entry.maxHitPoints());
    }
    validateFiniteFloats(entry.hitOffsetZ(), VEC3_LENGTH, "hitOffsetZ", prefix);
    if (!Float.isFinite(entry.mountOffset()) || entry.mountOffset() < 0f) {
      throw new IOException(prefix + "mountOffset must be finite and >= 0, got " + entry.mountOffset());
    }
    validateProbabilityInclusive(entry.defenseChance(), "defenseChance", prefix);
  }

  private static void validateUnit(Tribe tribe, UnitType type, TribesManifest.UnitEntry entry, String sourceName)
      throws IOException {
    String prefix = "Unit '" + tribe + "." + type + "' in " + sourceName + ": ";
    if (entry.nameKey().isBlank()) {
      throw new IOException(prefix + "nameKey must not be blank");
    }
    validateLogicalId(entry.model(), prefix);
    validatePositiveFinite(entry.metersPerSecond(), "metersPerSecond", prefix);
    validateFiniteFloats(entry.hitOffsetZ(), UNIT_HIT_OFFSET_LENGTH, "hitOffsetZ", prefix);
    validateProbabilityInclusive(entry.defenseChance(), "defenseChance", prefix);
    if (entry.maxHitPoints() <= 0) {
      throw new IOException(prefix + "maxHitPoints must be > 0, got " + entry.maxHitPoints());
    }
    if (entry.statusValue() <= 0) {
      throw new IOException(prefix + "statusValue must be > 0, got " + entry.statusValue());
    }
    Integer maxCarry = entry.maxCarryResources();
    if (maxCarry != null && maxCarry <= 0) {
      throw new IOException(prefix + "maxCarryResources must be > 0, got " + maxCarry);
    }
    validateWeapon(type, entry.weapon(), prefix);
  }

  private static void validateWeapon(UnitType unitType, TribesManifest.WeaponSpec weapon, String prefix)
      throws IOException {
    String weaponPrefix = prefix + "weapon: ";
    validateProbabilityPositive(weapon.hitChance(), "hitChance", weaponPrefix);
    if (!Float.isFinite(weapon.range()) || weapon.range() < 0f) {
      throw new IOException(weaponPrefix + "range must be finite and >= 0, got " + weapon.range());
    }
    validateRatio(weapon.releaseRatio(), "releaseRatio", weaponPrefix);
    List<Integer> legacyRatio = weapon.legacyReleaseRatio();
    if (legacyRatio != null) {
      validateRatio(legacyRatio, "legacyReleaseRatio", weaponPrefix);
    }
    if (weapon instanceof TribesManifest.ThrowingSpec throwing) {
      WeaponTier expectedTier = unitType.getWeaponTier();
      if (expectedTier != null && throwing.tier() != expectedTier) {
        throw new IOException(
            weaponPrefix + "tier '" + throwing.tier() + "' does not match unit type tier '" + expectedTier + "'");
      }
      if (throwing.damage() <= 0) {
        throw new IOException(weaponPrefix + "damage must be > 0, got " + throwing.damage());
      }
      validateFiniteFloats(throwing.offset(), VEC3_LENGTH, "offset", weaponPrefix);
      TribesManifest.@Nullable BounceSpecEntry bounce = throwing.bounce();
      if (bounce != null) {
        if (bounce.scanRadius() <= 0) {
          throw new IOException(weaponPrefix + "bounce.scanRadius must be > 0, got " + bounce.scanRadius());
        }
        validateProbabilityPositive(bounce.bounceChance(), "bounce.bounceChance", weaponPrefix);
        Float bouncingMps = bounce.bouncingMetersPerSecond();
        if (bouncingMps != null) {
          validatePositiveFinite(bouncingMps, "bounce.bouncingMetersPerSecond", weaponPrefix);
        }
      }
    }
  }

  private static void validateMagic(Tribe tribe, int index, TribesManifest.MagicSpec magic, String sourceName)
      throws IOException {
    String prefix = "Magic '" + tribe + "[" + index + "]:" + magic.magicType() + "' in " + sourceName + ": ";
    validateFiniteFloats(magic.offset(), VEC3_LENGTH, "offset", prefix);
    validatePositiveFinite(magic.secondsPerAnim(), "secondsPerAnim", prefix);
    validateRatio(magic.initRatio(), "initRatio", prefix);
    validateRatio(magic.releaseRatio(), "releaseRatio", prefix);
    long initCross = (long) magic.initRatio().get(0) * (long) magic.releaseRatio().get(1);
    long releaseCross = (long) magic.releaseRatio().get(0) * (long) magic.initRatio().get(1);
    if (initCross > releaseCross) {
      throw new IOException(
          prefix + "initRatio " + magic.initRatio() + " must be <= releaseRatio " + magic.releaseRatio());
    }
    switch (magic) {
      case TribesManifest.StunSpec stun -> {
        validatePositiveFinite(stun.hitRadius(), "hitRadius", prefix);
        validatePositiveFinite(stun.stunTimeClosest(), "stunTimeClosest", prefix);
        validatePositiveFinite(stun.stunTimeFarthest(), "stunTimeFarthest", prefix);
        if (stun.stunTimeClosest() < stun.stunTimeFarthest()) {
          throw new IOException(
              prefix
                  + "stunTimeClosest ("
                  + stun.stunTimeClosest()
                  + ") must be >= stunTimeFarthest ("
                  + stun.stunTimeFarthest()
                  + ")");
        }
      }
      case TribesManifest.SonicBlastSpec sonic -> {
        validatePositiveFinite(sonic.hitRadius(), "hitRadius", prefix);
        validatePositiveFinite(sonic.hitChanceClosest(), "hitChanceClosest", prefix);
        validatePositiveFinite(sonic.hitChanceFarthest(), "hitChanceFarthest", prefix);
        if (sonic.hitChanceClosest() < sonic.hitChanceFarthest()) {
          throw new IOException(
              prefix
                  + "hitChanceClosest ("
                  + sonic.hitChanceClosest()
                  + ") must be >= hitChanceFarthest ("
                  + sonic.hitChanceFarthest()
                  + ")");
        }
        if (sonic.damageFarthest() <= 0) {
          throw new IOException(prefix + "damageFarthest must be > 0, got " + sonic.damageFarthest());
        }
        if (sonic.damageClosest() < sonic.damageFarthest()) {
          throw new IOException(
              prefix
                  + "damageClosest ("
                  + sonic.damageClosest()
                  + ") must be >= damageFarthest ("
                  + sonic.damageFarthest()
                  + ")");
        }
        validatePositiveFinite(sonic.seconds(), "seconds", prefix);
      }
      case TribesManifest.PoisonFogSpec poison -> {
        validatePositiveFinite(poison.hitRadius(), "hitRadius", prefix);
        validatePositiveFinite(poison.hitChance(), "hitChance", prefix);
        validatePositiveFinite(poison.interval(), "interval", prefix);
        validatePositiveFinite(poison.duration(), "duration", prefix);
        if (poison.damage() <= 0) {
          throw new IOException(prefix + "damage must be > 0, got " + poison.damage());
        }
      }
      case TribesManifest.LightningCloudSpec lightning -> {
        validatePositiveFinite(lightning.secondsToLive(), "secondsToLive", prefix);
        validatePositiveFinite(lightning.secondsPerHit(), "secondsPerHit", prefix);
        validatePositiveFinite(lightning.metersPerSecond(), "metersPerSecond", prefix);
        validatePositiveFinite(lightning.hitChance(), "hitChance", prefix);
        if (lightning.damage() <= 0) {
          throw new IOException(prefix + "damage must be > 0, got " + lightning.damage());
        }
        validatePositiveFinite(lightning.height(), "height", prefix);
      }
    }
  }

  private static void validateLogicalId(String modelId, String prefix) throws IOException {
    if (modelId.isBlank() || !LOGICAL_ID_PATTERN.matcher(modelId).matches()) {
      throw new IOException(prefix + "invalid logical model ID '" + modelId + "'");
    }
  }

  private static void validateFiniteFloats(List<Float> values, int expectedLength, String fieldName, String prefix)
      throws IOException {
    if (values.size() != expectedLength) {
      throw new IOException(prefix + fieldName + " must have length " + expectedLength + ", got " + values.size());
    }
    for (int i = 0; i < values.size(); i++) {
      float v = values.get(i);
      if (!Float.isFinite(v)) {
        throw new IOException(prefix + fieldName + "[" + i + "] must be finite, got " + v);
      }
    }
  }

  private static void validatePositiveFinite(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value <= 0f) {
      throw new IOException(prefix + fieldName + " must be finite and > 0, got " + value);
    }
  }

  private static void validateProbabilityInclusive(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value < 0f || value > 1f) {
      throw new IOException(prefix + fieldName + " must be finite and in [0, 1], got " + value);
    }
  }

  private static void validateProbabilityPositive(float value, String fieldName, String prefix) throws IOException {
    if (!Float.isFinite(value) || value <= 0f || value > 1f) {
      throw new IOException(prefix + fieldName + " must be finite and in (0, 1], got " + value);
    }
  }

  private static void validateRatio(List<Integer> ratio, String fieldName, String prefix) throws IOException {
    if (ratio.size() != RATIO_LENGTH) {
      throw new IOException(prefix + fieldName + " must have length " + RATIO_LENGTH + ", got " + ratio.size());
    }
    int numerator = ratio.get(0);
    int denominator = ratio.get(1);
    if (numerator < 0 || denominator <= 0 || numerator > denominator) {
      throw new IOException(
          prefix
              + fieldName
              + " must satisfy 0 <= num <= den and den > 0, got ["
              + numerator
              + ", "
              + denominator
              + "]");
    }
  }
}
