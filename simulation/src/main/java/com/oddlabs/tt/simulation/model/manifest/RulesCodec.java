package com.oddlabs.tt.simulation.model.manifest;

import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.validateNonNegativeFinite;
import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.validatePositiveFinite;
import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.validatePositiveInt;
import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.validatePositiveRatio;
import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.validatePositiveUnitRatio;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.SimulationConfig;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.util.SerdeMappers;
import io.micronaut.serde.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;

/// Reflection-free Micronaut Serde codec and validator for {@link RulesManifest}.
final class RulesCodec {
  private static final ObjectMapper MAPPER = SerdeMappers.strictJsonMapper();

  private RulesCodec() {}

  /// Validates and serializes `manifest` as JSON to `out`.
  static void write(OutputStream out, RulesManifest manifest) throws IOException {
    validate(manifest, "output");
    try {
      MAPPER.writeValue(out, manifest);
    } catch (IllegalArgumentException e) {
      throw new IOException("Failed to serialize rules manifest", e);
    }
  }

  /// Deserializes and validates a {@link RulesManifest} JSON stream from `in`.
  static RulesManifest read(InputStream in, String sourceName) throws IOException {
    RulesManifest manifest;
    try {
      manifest = MAPPER.readValue(in, RulesManifest.class);
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new IOException("Invalid rules manifest in " + sourceName, e);
    }
    if (manifest == null) {
      throw new IOException("Rules manifest was null in " + sourceName);
    }
    validate(manifest, sourceName);
    return manifest;
  }

  /// Validates structural, domain, invariant, and numerical constraints of `manifest`.
  static void validate(RulesManifest manifest, String sourceName) throws IOException {
    if (manifest.version() != RulesManifest.FORMAT_VERSION) {
      throw new IOException(
          "Unsupported rules manifest version "
              + manifest.version()
              + " in "
              + sourceName
              + " (expected "
              + RulesManifest.FORMAT_VERSION
              + ")");
    }
    validateWorld(manifest.world(), sourceName);
    validatePlayer(manifest.player(), sourceName);
    validateBuilding(manifest.building(), sourceName);
    validateProduction(manifest.production(), sourceName);
    validateWeaponTiers(manifest.weaponTiers(), sourceName);
    validateSupplies(manifest.supplies(), sourceName);
    validateCombat(manifest.combat(), sourceName);
    validateUnits(manifest.units(), sourceName);
    validateMagic(manifest.magic(), sourceName);
  }

  private static void validateWorld(RulesManifest.WorldEntry world, String sourceName) throws IOException {
    String prefix = "world in " + sourceName + ": ";
    if (world.tickMilliseconds() != AnimationManager.ANIMATION_MILLISECONDS_PER_TICK) {
      throw new IOException(
          prefix
              + "tickMilliseconds must match AnimationManager.ANIMATION_MILLISECONDS_PER_TICK ("
              + AnimationManager.ANIMATION_MILLISECONDS_PER_TICK
              + "), got "
              + world.tickMilliseconds());
    }
    if (world.metersPerGridUnit() != HeightMap.METERS_PER_UNIT_GRID) {
      throw new IOException(
          prefix
              + "metersPerGridUnit must match HeightMap.METERS_PER_UNIT_GRID ("
              + HeightMap.METERS_PER_UNIT_GRID
              + "), got "
              + world.metersPerGridUnit());
    }
    if (world.gridUnitsPerPatchExp() != HeightMap.GRID_UNITS_PER_PATCH_EXP) {
      throw new IOException(
          prefix
              + "gridUnitsPerPatchExp must match HeightMap.GRID_UNITS_PER_PATCH_EXP ("
              + HeightMap.GRID_UNITS_PER_PATCH_EXP
              + "), got "
              + world.gridUnitsPerPatchExp());
    }
    if (Float.compare(world.seaLevelFraction(), SimulationConfig.SEA_LEVEL) != 0) {
      throw new IOException(
          prefix
              + "seaLevelFraction must match SimulationConfig.SEA_LEVEL ("
              + SimulationConfig.SEA_LEVEL
              + "), got "
              + world.seaLevelFraction());
    }
    Map<GameSpeed, Float> multipliers = world.gameSpeedMultipliers();
    for (GameSpeed speed : GameSpeed.values()) {
      Float value = multipliers.get(speed);
      if (value == null) {
        throw new IOException(prefix + "missing gameSpeedMultipliers entry '" + speed + "'");
      }
      if (speed == GameSpeed.PAUSE) {
        if (!Float.isFinite(value) || value != 0f) {
          throw new IOException(prefix + "gameSpeedMultipliers.PAUSE must be 0, got " + value);
        }
      } else {
        validatePositiveFinite(value, "gameSpeedMultipliers." + speed, prefix);
      }
    }
  }

  private static void validatePlayer(RulesManifest.PlayerEntry player, String sourceName) throws IOException {
    String prefix = "player in " + sourceName + ": ";
    validatePositiveInt(player.initialUnitCount(), "initialUnitCount", prefix);
    if (player.defaultMaxUnitCount() < player.initialUnitCount()) {
      throw new IOException(
          prefix
              + "defaultMaxUnitCount ("
              + player.defaultMaxUnitCount()
              + ") must be >= initialUnitCount ("
              + player.initialUnitCount()
              + ")");
    }
    validatePositiveInt(player.maxBuildingCount(), "maxBuildingCount", prefix);
    validatePositiveFinite(player.radialSpawnRadiusMeters(), "radialSpawnRadiusMeters", prefix);
  }

  private static void validateBuilding(RulesManifest.BuildingEntry building, String sourceName) throws IOException {
    String prefix = "building in " + sourceName + ": ";
    validatePositiveRatio(building.removeDelaySeconds(), "removeDelaySeconds", prefix);
    if (building.placingBorderGridTiles() < 0) {
      throw new IOException(prefix + "placingBorderGridTiles must be >= 0, got " + building.placingBorderGridTiles());
    }
    validatePositiveInt(building.armoryMaxSupplyCount(), "armoryMaxSupplyCount", prefix);
    validatePositiveUnitRatio(building.chieftainProgressPerTick(), "chieftainProgressPerTick", prefix);
    validatePositiveFinite(building.reproductionMinEffectiveUnits(), "reproductionMinEffectiveUnits", prefix);
    validatePositiveRatio(building.reproductionBaseRatePerSecond(), "reproductionBaseRatePerSecond", prefix);
    validatePositiveRatio(building.reproductionExponent(), "reproductionExponent", prefix);
  }

  private static void validateProduction(RulesManifest.ProductionEntry production, String sourceName)
      throws IOException {
    String prefix = "production in " + sourceName + ": ";
    validatePositiveInt(production.infiniteLimit(), "infiniteLimit", prefix);
    validatePositiveFinite(production.forgeMaxBreakSeconds(), "forgeMaxBreakSeconds", prefix);
    validatePositiveUnitRatio(production.forgeBreakProbability(), "forgeBreakProbability", prefix);
    validatePositiveFinite(production.peonDeploySeconds(), "peonDeploySeconds", prefix);
  }

  private static void validateWeaponTiers(Map<WeaponTier, RulesManifest.WeaponTierEntry> weaponTiers, String sourceName)
      throws IOException {
    for (WeaponTier tier : WeaponTier.values()) {
      RulesManifest.WeaponTierEntry entry = weaponTiers.get(tier);
      if (entry == null) {
        throw new IOException("weaponTiers in " + sourceName + ": missing entry '" + tier + "'");
      }
      String prefix = "weaponTiers." + tier + " in " + sourceName + ": ";
      if (entry.cost().isEmpty()) {
        throw new IOException(prefix + "cost must not be empty");
      }
      for (Map.Entry<SupplyType, Integer> costEntry : entry.cost().entrySet()) {
        validatePositiveInt(costEntry.getValue(), "cost." + costEntry.getKey(), prefix);
      }
      validatePositiveFinite(entry.buildManSeconds(), "buildManSeconds", prefix);
      validatePositiveInt(entry.statusMultiplier(), "statusMultiplier", prefix);
      validatePositiveFinite(entry.flightMetersPerSecond(), "flightMetersPerSecond", prefix);
      validatePositiveFinite(entry.deploySeconds(), "deploySeconds", prefix);
    }
  }

  private static void validateSupplies(RulesManifest.SuppliesEntry supplies, String sourceName) throws IOException {
    String prefix = "supplies in " + sourceName + ": ";
    validatePositiveInt(supplies.hitsPerHarvest(), "hitsPerHarvest", prefix);
    Map<SupplyType, Integer> initialCounts = supplies.initialCounts();
    for (SupplyType type : SupplyType.getValues()) {
      Integer count = initialCounts.get(type);
      if (count == null) {
        throw new IOException(prefix + "missing initialCounts entry '" + type + "'");
      }
      validatePositiveInt(count, "initialCounts." + type, prefix);
    }
    validatePositiveFinite(supplies.respawnCheckIntervalSeconds(), "respawnCheckIntervalSeconds", prefix);
    if (!Float.isFinite(supplies.maxEmptyFraction())
        || supplies.maxEmptyFraction() <= 0f
        || supplies.maxEmptyFraction() > 1f) {
      throw new IOException(
          prefix + "maxEmptyFraction must be finite and in (0, 1], got " + supplies.maxEmptyFraction());
    }
    validateRubber(supplies.rubber(), sourceName);
  }

  private static void validateRubber(RulesManifest.RubberEntry rubber, String sourceName) throws IOException {
    String prefix = "supplies.rubber in " + sourceName + ": ";
    validatePositiveFinite(rubber.spawnCheckIntervalSeconds(), "spawnCheckIntervalSeconds", prefix);
    validatePositiveInt(rubber.maxGroups(), "maxGroups", prefix);
    validatePositiveInt(rubber.minChickensPerGroup(), "minChickensPerGroup", prefix);
    if (rubber.maxChickensPerGroup() < rubber.minChickensPerGroup()) {
      throw new IOException(
          prefix
              + "maxChickensPerGroup ("
              + rubber.maxChickensPerGroup()
              + ") must be >= minChickensPerGroup ("
              + rubber.minChickensPerGroup()
              + ")");
    }
    validatePositiveFinite(rubber.speedMetersPerSecond(), "speedMetersPerSecond", prefix);
    validatePositiveInt(rubber.maxMoveGridRadius(), "maxMoveGridRadius", prefix);
  }

  private static void validateCombat(RulesManifest.CombatEntry combat, String sourceName) throws IOException {
    String prefix = "combat in " + sourceName + ": ";
    validatePositiveInt(combat.unitScanRangeGridTiles(), "unitScanRangeGridTiles", prefix);
    if (!Float.isFinite(combat.terrainMaxHitBonus())
        || combat.terrainMaxHitBonus() < 0f
        || combat.terrainMaxHitBonus() > 1f) {
      throw new IOException(
          prefix + "terrainMaxHitBonus must be finite and in [0, 1], got " + combat.terrainMaxHitBonus());
    }
    validatePositiveFinite(combat.terrainBonusHeightSpanMeters(), "terrainBonusHeightSpanMeters", prefix);
    validateTower(combat.tower(), sourceName);
  }

  private static void validateTower(RulesManifest.TowerEntry tower, String sourceName) throws IOException {
    String prefix = "combat.tower in " + sourceName + ": ";
    validateNonNegativeFinite(tower.rangeBonusMeters(), "rangeBonusMeters", prefix);
    validatePositiveFinite(tower.attackHitChanceMultiplier(), "attackHitChanceMultiplier", prefix);
    validatePositiveInt(tower.statusValueMultiplier(), "statusValueMultiplier", prefix);
  }

  private static void validateUnits(RulesManifest.UnitsEntry units, String sourceName) throws IOException {
    String prefix = "units in " + sourceName + ": ";
    validatePositiveUnitRatio(units.transportSpeedScale(), "transportSpeedScale", prefix);
    validatePositiveFinite(units.attackCycleSeconds(), "attackCycleSeconds", prefix);
    validatePositiveFinite(units.harvestCycleSeconds(), "harvestCycleSeconds", prefix);
    validatePositiveFinite(units.repairCycleSeconds(), "repairCycleSeconds", prefix);
    validatePositiveInt(units.repairsPerWood(), "repairsPerWood", prefix);
    validatePositiveFinite(units.idleScanDelayMinSeconds(), "idleScanDelayMinSeconds", prefix);
    validatePositiveFinite(units.idleScanDelayMaxSeconds(), "idleScanDelayMaxSeconds", prefix);
    if (units.idleScanDelayMaxSeconds() < units.idleScanDelayMinSeconds()) {
      throw new IOException(
          prefix
              + "idleScanDelayMaxSeconds ("
              + units.idleScanDelayMaxSeconds()
              + ") must be >= idleScanDelayMinSeconds ("
              + units.idleScanDelayMinSeconds()
              + ")");
    }
    validatePositiveFinite(units.deathAnimationSeconds(), "deathAnimationSeconds", prefix);
    validateNonNegativeFinite(units.deathLyingSeconds(), "deathLyingSeconds", prefix);
    validateNonNegativeFinite(units.deathCorpsePersistenceSeconds(), "deathCorpsePersistenceSeconds", prefix);
  }

  private static void validateMagic(RulesManifest.MagicEntry magic, String sourceName) throws IOException {
    String prefix = "magic in " + sourceName + ": ";
    Map<MagicType, Float> maxEnergySeconds = magic.maxEnergySeconds();
    for (MagicType type : MagicType.values()) {
      Float value = maxEnergySeconds.get(type);
      if (value == null) {
        throw new IOException(prefix + "missing maxEnergySeconds entry '" + type + "'");
      }
      validatePositiveFinite(value, "maxEnergySeconds." + type, prefix);
    }
  }
}
