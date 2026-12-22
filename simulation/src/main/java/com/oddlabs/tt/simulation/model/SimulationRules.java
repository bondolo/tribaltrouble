package com.oddlabs.tt.simulation.model;

import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.evaluateRatio;
import static com.oddlabs.tt.simulation.model.manifest.ManifestValidation.immutableEnumMap;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest;
import java.util.EnumMap;
import java.util.Map;

/// Immutable validated simulation rules loaded from `rules.json`.
public record SimulationRules(
    WorldRules world,
    PlayerRules player,
    BuildingRules building,
    ProductionRules production,
    Map<WeaponTier, WeaponTierRules> weaponTiers,
    SupplyRules supplies,
    RubberRules rubber,
    CombatRules combat,
    TowerRules tower,
    UnitRules units,
    DeathRules death,
    MagicRules magic) {

  public SimulationRules {
    weaponTiers = immutableEnumMap(WeaponTier.class, weaponTiers);
    requireAllKeys(WeaponTier.values(), weaponTiers, "weaponTiers");
  }

  /// Translates a validated {@link RulesManifest} into immutable domain rules with pre-evaluated `float` ratios.
  static SimulationRules fromManifest(RulesManifest manifest) {
    RulesManifest.WorldEntry w = manifest.world();
    WorldRules worldRules =
        new WorldRules(
            w.tickMilliseconds(),
            w.metersPerGridUnit(),
            w.gridUnitsPerPatchExp(),
            w.seaLevelFraction(),
            w.gameSpeedMultipliers());

    RulesManifest.PlayerEntry p = manifest.player();
    PlayerRules playerRules =
        new PlayerRules(
            p.initialUnitCount(), p.defaultMaxUnitCount(), p.maxBuildingCount(), p.radialSpawnRadiusMeters());

    RulesManifest.BuildingEntry b = manifest.building();
    BuildingRules buildingRules =
        new BuildingRules(
            evaluateRatio(b.removeDelaySeconds()),
            b.placingBorderGridTiles(),
            b.armoryMaxSupplyCount(),
            evaluateRatio(b.chieftainProgressPerTick()),
            b.reproductionMinEffectiveUnits(),
            evaluateRatio(b.reproductionBaseRatePerSecond()),
            evaluateRatio(b.reproductionExponent()));

    RulesManifest.ProductionEntry pr = manifest.production();
    ProductionRules productionRules =
        new ProductionRules(
            pr.infiniteLimit(),
            pr.forgeMaxBreakSeconds(),
            evaluateRatio(pr.forgeBreakProbability()),
            pr.peonDeploySeconds());

    EnumMap<WeaponTier, WeaponTierRules> tierRules = new EnumMap<>(WeaponTier.class);
    for (Map.Entry<WeaponTier, RulesManifest.WeaponTierEntry> entry : manifest.weaponTiers().entrySet()) {
      RulesManifest.WeaponTierEntry t = entry.getValue();
      tierRules.put(
          entry.getKey(),
          new WeaponTierRules(
              new Cost(t.cost()),
              t.buildManSeconds(),
              t.statusMultiplier(),
              t.flightMetersPerSecond(),
              t.deploySeconds()));
    }

    RulesManifest.SuppliesEntry s = manifest.supplies();
    RulesManifest.RubberEntry r = s.rubber();
    RubberRules rubberRules =
        new RubberRules(
            r.spawnCheckIntervalSeconds(),
            r.maxGroups(),
            r.minChickensPerGroup(),
            r.maxChickensPerGroup(),
            r.speedMetersPerSecond(),
            r.maxMoveGridRadius());
    SupplyRules supplyRules =
        new SupplyRules(s.hitsPerHarvest(), s.initialCounts(), s.respawnCheckIntervalSeconds(), s.maxEmptyFraction());

    RulesManifest.CombatEntry c = manifest.combat();
    RulesManifest.TowerEntry tw = c.tower();
    TowerRules towerRules =
        new TowerRules(tw.rangeBonusMeters(), tw.attackHitChanceMultiplier(), tw.statusValueMultiplier());
    CombatRules combatRules =
        new CombatRules(c.unitScanRangeGridTiles(), c.terrainMaxHitBonus(), c.terrainBonusHeightSpanMeters());

    RulesManifest.UnitsEntry u = manifest.units();
    DeathRules deathRules =
        new DeathRules(u.deathAnimationSeconds(), u.deathLyingSeconds(), u.deathCorpsePersistenceSeconds());
    UnitRules unitRules =
        new UnitRules(
            evaluateRatio(u.transportSpeedScale()),
            u.attackCycleSeconds(),
            u.harvestCycleSeconds(),
            u.repairCycleSeconds(),
            u.repairsPerWood(),
            u.idleScanDelayMinSeconds(),
            u.idleScanDelayMaxSeconds());

    MagicRules magicRules = new MagicRules(manifest.magic().maxEnergySeconds());

    return new SimulationRules(
        worldRules,
        playerRules,
        buildingRules,
        productionRules,
        tierRules,
        supplyRules,
        rubberRules,
        combatRules,
        towerRules,
        unitRules,
        deathRules,
        magicRules);
  }

  public WeaponTierRules weaponTier(WeaponTier tier) {
    return requireValue(weaponTiers, tier, "weapon tier rules");
  }

  public float deploySeconds(DeployType deployType) {
    WeaponTier tier = WeaponTier.fromDeployType(deployType);
    return tier != null ? weaponTier(tier).deploySeconds() : production.peonDeploySeconds();
  }

  private static <K extends Enum<K>> void requireAllKeys(K[] required, Map<K, ?> map, String name) {
    for (K key : required) {
      if (!map.containsKey(key)) {
        throw new IllegalArgumentException("Missing " + name + " entry for " + key);
      }
    }
  }

  private static <K extends Enum<K>, V> V requireValue(Map<K, V> map, K key, String name) {
    V value = map.get(key);
    if (value == null) {
      throw new IllegalArgumentException("No " + name + " configured for " + key);
    }
    return value;
  }

  /// World clock, grid layout invariants, and game speed multipliers.
  public record WorldRules(
      long tickMilliseconds,
      int metersPerGridUnit,
      int gridUnitsPerPatchExp,
      float seaLevelFraction,
      Map<GameSpeed, Float> gameSpeedMultipliers) {
    public WorldRules {
      gameSpeedMultipliers = immutableEnumMap(GameSpeed.class, gameSpeedMultipliers);
      requireAllKeys(GameSpeed.values(), gameSpeedMultipliers, "gameSpeedMultipliers");
    }

    public float gameSpeedMultiplier(GameSpeed speed) {
      return requireValue(gameSpeedMultipliers, speed, "game speed multiplier");
    }
  }

  /// Per-player unit and building limits and starting spawn radius.
  public record PlayerRules(
      int initialUnitCount, int defaultMaxUnitCount, int maxBuildingCount, float radialSpawnRadiusMeters) {}

  /// Building destruction, placement, storage, chieftain training, and reproduction parameters.
  public record BuildingRules(
      float removeDelaySeconds,
      int placingBorderGridTiles,
      int armoryMaxSupplyCount,
      float chieftainProgressPerTick,
      float reproductionMinEffectiveUnits,
      float reproductionBaseRatePerSecond,
      float reproductionExponent) {}

  /// Armory forge and unit deployment parameters.
  public record ProductionRules(
      int infiniteLimit, float forgeMaxBreakSeconds, float forgeBreakProbability, float peonDeploySeconds) {}

  /// Manufacturing cost, timing, scoring, flight speed, and deploy timing for a weapon tier.
  public record WeaponTierRules(
      Cost cost, float buildManSeconds, int statusMultiplier, float flightMetersPerSecond, float deploySeconds) {}

  /// Supply node harvesting and respawn parameters.
  public record SupplyRules(
      int hitsPerHarvest,
      Map<SupplyType, Integer> initialCounts,
      float respawnCheckIntervalSeconds,
      float maxEmptyFraction) {
    public SupplyRules {
      initialCounts = immutableEnumMap(SupplyType.class, initialCounts);
      requireAllKeys(SupplyType.getValues(), initialCounts, "initialCounts");
    }

    public int initialCount(SupplyType type) {
      return requireValue(initialCounts, type, "initial supply count");
    }
  }

  /// Rubber chicken group spawning and movement parameters.
  public record RubberRules(
      float spawnCheckIntervalSeconds,
      int maxGroups,
      int minChickensPerGroup,
      int maxChickensPerGroup,
      float speedMetersPerSecond,
      int maxMoveGridRadius) {}

  /// Combat scanning and terrain elevation bonus parameters.
  public record CombatRules(int unitScanRangeGridTiles, float terrainMaxHitBonus, float terrainBonusHeightSpanMeters) {
    public CombatRules {
      if (unitScanRangeGridTiles <= 0) {
        throw new IllegalArgumentException("unitScanRangeGridTiles must be > 0, got " + unitScanRangeGridTiles);
      }
      if (!Float.isFinite(terrainMaxHitBonus) || terrainMaxHitBonus < 0f || terrainMaxHitBonus > 1f) {
        throw new IllegalArgumentException(
            "terrainMaxHitBonus must be finite and in [0, 1], got " + terrainMaxHitBonus);
      }
      if (!Float.isFinite(terrainBonusHeightSpanMeters) || terrainBonusHeightSpanMeters <= 0f) {
        throw new IllegalArgumentException(
            "terrainBonusHeightSpanMeters must be finite and > 0, got " + terrainBonusHeightSpanMeters);
      }
    }

    /// Elevation hit-chance bonus per meter of height difference in IEEE-754 binary32 precision.
    public float terrainBonusPerMeter() {
      return terrainMaxHitBonus / terrainBonusHeightSpanMeters;
    }
  }

  /// Bonus parameters applied to warriors garrisoned inside defensive towers.
  public record TowerRules(float rangeBonusMeters, float attackHitChanceMultiplier, int statusValueMultiplier) {}

  /// Shared unit state cycle timings and movement modifiers.
  public record UnitRules(
      float transportSpeedScale,
      float attackCycleSeconds,
      float harvestCycleSeconds,
      float repairCycleSeconds,
      int repairsPerWood,
      float idleScanDelayMinSeconds,
      float idleScanDelayMaxSeconds) {}

  /// Death animation, corpse pause, and persistence durations.
  public record DeathRules(float animationSeconds, float lyingSeconds, float corpsePersistenceSeconds) {}

  /// Magic spell energy capacities.
  public record MagicRules(Map<MagicType, Float> maxEnergySeconds) {
    public MagicRules {
      maxEnergySeconds = immutableEnumMap(MagicType.class, maxEnergySeconds);
      requireAllKeys(MagicType.values(), maxEnergySeconds, "maxEnergySeconds");
    }

    public float maxEnergySeconds(MagicType type) {
      return requireValue(maxEnergySeconds, type, "max energy");
    }
  }
}
