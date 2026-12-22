package com.oddlabs.tt.simulation.model.manifest;

import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.immutableEnumMap;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import io.micronaut.serde.annotation.Serdeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/// Format-independent manifest of shared simulation rules loaded from `rules.json`.
@Serdeable
public record RulesManifest(
    int version,
    WorldEntry world,
    PlayerEntry player,
    BuildingEntry building,
    ProductionEntry production,
    Map<WeaponTier, WeaponTierEntry> weaponTiers,
    SuppliesEntry supplies,
    CombatEntry combat,
    UnitsEntry units,
    MagicEntry magic) {
  public static final int FORMAT_VERSION = 1;
  public static final String RESOURCE_PATH = "/data/rules.json";

  public RulesManifest {
    weaponTiers = immutableEnumMap(WeaponTier.class, weaponTiers);
  }

  /// Loads and validates a fresh {@link RulesManifest} from {@link #RESOURCE_PATH}.
  public static RulesManifest load() throws IOException {
    try (InputStream in = RulesManifest.class.getResourceAsStream(RESOURCE_PATH)) {
      if (in == null) {
        throw new IOException("Rules manifest resource not found: " + RESOURCE_PATH);
      }
      return RulesCodec.read(in, RESOURCE_PATH);
    }
  }

  /// World clock, grid layout invariants, and speed multipliers.
  @Serdeable
  public record WorldEntry(
      long tickMilliseconds,
      int metersPerGridUnit,
      int gridUnitsPerPatchExp,
      float seaLevelFraction,
      Map<GameSpeed, Float> gameSpeedMultipliers) {
    public WorldEntry {
      gameSpeedMultipliers = immutableEnumMap(GameSpeed.class, gameSpeedMultipliers);
    }
  }

  /// Per-player unit and building caps and starting spawn radius.
  @Serdeable
  public record PlayerEntry(
      int initialUnitCount, int defaultMaxUnitCount, int maxBuildingCount, float radialSpawnRadiusMeters) {}

  /// Building destruction, placement, storage, chieftain training, and reproduction rules.
  @Serdeable
  public record BuildingEntry(
      List<Integer> removeDelaySeconds,
      int placingBorderGridTiles,
      int armoryMaxSupplyCount,
      List<Integer> chieftainProgressPerTick,
      float reproductionMinEffectiveUnits,
      List<Integer> reproductionBaseRatePerSecond,
      List<Integer> reproductionExponent) {
    public BuildingEntry {
      removeDelaySeconds = List.copyOf(removeDelaySeconds);
      chieftainProgressPerTick = List.copyOf(chieftainProgressPerTick);
      reproductionBaseRatePerSecond = List.copyOf(reproductionBaseRatePerSecond);
      reproductionExponent = List.copyOf(reproductionExponent);
    }
  }

  /// Armory forge and unit deployment timing rules.
  @Serdeable
  public record ProductionEntry(
      int infiniteLimit, float forgeMaxBreakSeconds, List<Integer> forgeBreakProbability, float peonDeploySeconds) {
    public ProductionEntry {
      forgeBreakProbability = List.copyOf(forgeBreakProbability);
    }
  }

  /// Shared weapon tier manufacturing cost, timing, scoring, and projectile flight parameters.
  @Serdeable
  public record WeaponTierEntry(
      Map<SupplyType, Integer> cost,
      float buildManSeconds,
      int statusMultiplier,
      float flightMetersPerSecond,
      float deploySeconds) {
    public WeaponTierEntry {
      cost = immutableEnumMap(SupplyType.class, cost);
    }
  }

  /// Harvestable resource node and respawn parameters.
  @Serdeable
  public record SuppliesEntry(
      int hitsPerHarvest,
      Map<SupplyType, Integer> initialCounts,
      float respawnCheckIntervalSeconds,
      float maxEmptyFraction,
      RubberEntry rubber) {
    public SuppliesEntry {
      initialCounts = immutableEnumMap(SupplyType.class, initialCounts);
    }
  }

  /// Rubber chicken group spawning and movement parameters.
  @Serdeable
  public record RubberEntry(
      float spawnCheckIntervalSeconds,
      int maxGroups,
      int minChickensPerGroup,
      int maxChickensPerGroup,
      float speedMetersPerSecond,
      int maxMoveGridRadius) {}

  /// Combat scanning, elevation bonus, and tower garrison parameters.
  @Serdeable
  public record CombatEntry(
      int unitScanRangeGridTiles, float terrainMaxHitBonus, float terrainBonusHeightSpanMeters, TowerEntry tower) {}

  /// Bonus parameters applied to warriors garrisoned inside defensive towers.
  @Serdeable
  public record TowerEntry(float rangeBonusMeters, float attackHitChanceMultiplier, int statusValueMultiplier) {}

  /// Shared unit state cycle timings and movement modifiers.
  @Serdeable
  public record UnitsEntry(
      List<Integer> transportSpeedScale,
      float attackCycleSeconds,
      float harvestCycleSeconds,
      float repairCycleSeconds,
      int repairsPerWood,
      float idleScanDelayMinSeconds,
      float idleScanDelayMaxSeconds,
      float deathAnimationSeconds,
      float deathLyingSeconds,
      float deathCorpsePersistenceSeconds) {
    public UnitsEntry {
      transportSpeedScale = List.copyOf(transportSpeedScale);
    }
  }

  /// Magic spell energy recharge capacities.
  @Serdeable
  public record MagicEntry(Map<MagicType, Float> maxEnergySeconds) {
    public MagicEntry {
      maxEnergySeconds = immutableEnumMap(MagicType.class, maxEnergySeconds);
    }
  }
}
