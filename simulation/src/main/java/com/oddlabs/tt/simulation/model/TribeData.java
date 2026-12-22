package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.model.manifest.ManifestValidation;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest;
import com.oddlabs.tt.simulation.model.weapon.BounceSpec;
import com.oddlabs.tt.simulation.model.weapon.MagicCastTiming;
import com.oddlabs.tt.simulation.model.weapon.MagicFactory;
import com.oddlabs.tt.simulation.model.weapon.ThrowingWeaponSpec;
import com.oddlabs.tt.simulation.model.weapon.WeaponFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/// Immutable registry of playable tribe statistics and templates loaded from `tribes.json` and `geometry-bounds.json`.
public final class TribeData {
  private final Map<Tribe, TribeInfo> tribeInfos;
  private final BuildingFootprints buildingFootprints;
  private final float maxThrowRange;

  private TribeData(Map<Tribe, TribeInfo> tribeInfos, BuildingFootprints buildingFootprints, float maxThrowRange) {
    this.tribeInfos = Collections.unmodifiableMap(new EnumMap<>(tribeInfos));
    this.buildingFootprints = buildingFootprints;
    this.maxThrowRange = maxThrowRange;
  }

  /// Constructs a tribe registry from `manifest`, `geometryBounds`, and the specified legacy determinism mode.
  static TribeData fromManifest(TribesManifest manifest, GeometryBounds geometryBounds, boolean legacyDeterministic) {
    EnumMap<Tribe, TribeInfo> tribeInfos = new EnumMap<>(Tribe.class);
    int quartersSize = 0;
    int armorySize = 0;
    int overallMaxBuildingSize = 0;
    float maxThrowRange = 0f;

    for (Map.Entry<Tribe, TribesManifest.TribeEntry> entry : manifest.tribes().entrySet()) {
      Tribe tribe = entry.getKey();
      TribesManifest.TribeEntry tribeEntry = entry.getValue();

      EnumMap<BuildingType, BuildingTemplate> buildings = new EnumMap<>(BuildingType.class);
      for (Map.Entry<BuildingType, TribesManifest.BuildingEntry> buildingMapEntry : tribeEntry.buildings().entrySet()) {
        BuildingType type = buildingMapEntry.getKey();
        TribesManifest.BuildingEntry b = buildingMapEntry.getValue();
        buildings.put(type, createBuildingTemplate(type, b, geometryBounds));
        int placingSize = b.placingSize();
        overallMaxBuildingSize = Math.max(overallMaxBuildingSize, placingSize);
        switch (type) {
          case QUARTERS -> quartersSize = Math.max(quartersSize, placingSize);
          case ARMORY -> armorySize = Math.max(armorySize, placingSize);
          case TOWER -> {}
        }
      }

      EnumMap<UnitType, UnitTemplate> units = new EnumMap<>(UnitType.class);
      for (Map.Entry<UnitType, TribesManifest.UnitEntry> unitMapEntry : tribeEntry.units().entrySet()) {
        UnitType type = unitMapEntry.getKey();
        TribesManifest.UnitEntry u = unitMapEntry.getValue();
        WeaponFactory weaponFactory = createWeaponFactory(u.weapon(), legacyDeterministic);
        units.put(type, createUnitTemplate(type, u, weaponFactory, geometryBounds));
        maxThrowRange = Math.max(maxThrowRange, weaponFactory.getRange());
      }

      List<MagicType> magicOrder = new ArrayList<>(tribeEntry.magics().size());
      EnumMap<MagicType, MagicFactory> magicFactories = new EnumMap<>(MagicType.class);
      for (TribesManifest.MagicSpec magicSpec : tribeEntry.magics()) {
        MagicType magicType = magicSpec.magicType();
        magicOrder.add(magicType);
        magicFactories.put(magicType, createMagicFactory(magicSpec));
      }

      tribeInfos.put(tribe, new TribeInfo(tribe, buildings, units, magicOrder, magicFactories));
    }

    BuildingFootprints footprints = new BuildingFootprints(quartersSize, armorySize, overallMaxBuildingSize);
    return new TribeData(tribeInfos, footprints, maxThrowRange);
  }

  public TribeInfo getTribeInfo(Tribe tribe) {
    TribeInfo info = tribeInfos.get(tribe);
    if (info == null) {
      throw new IllegalArgumentException("No tribe info registered for tribe: " + tribe);
    }
    return info;
  }

  /// Returns the maximum building footprint sizes across all playable tribes.
  public BuildingFootprints buildingFootprints() {
    return buildingFootprints;
  }

  /// Returns the maximum weapon throwing range across all tribes and unit types.
  public float maxThrowRange() {
    return maxThrowRange;
  }

  private static BuildingTemplate createBuildingTemplate(
      BuildingType type, TribesManifest.BuildingEntry entry, GeometryBounds geometryBounds) {
    String prefix = entry.model();
    BuildingRoleFactory roleFactory =
        switch (type) {
          case QUARTERS -> QuartersRole::new;
          case ARMORY -> ArmoryRole::new;
          case TOWER -> TowerRole::new;
        };
    List<Float> hitOffsetZ = entry.hitOffsetZ();
    return new BuildingTemplate(
        type,
        entry.placingSize(),
        geometryBounds.bounds(prefix + "/built"),
        geometryBounds.bounds(prefix + "/halfbuilt"),
        geometryBounds.bounds(prefix + "/start"),
        entry.maxHitPoints(),
        roleFactory,
        entry.abilities(),
        hitOffsetZ.get(0),
        hitOffsetZ.get(1),
        hitOffsetZ.get(2),
        entry.mountOffset(),
        entry.defenseChance(),
        entry.nameKey());
  }

  private static UnitTemplate createUnitTemplate(
      UnitType type, TribesManifest.UnitEntry entry, WeaponFactory weaponFactory, GeometryBounds geometryBounds) {
    Integer maxCarry = entry.maxCarryResources();
    UnitSupplyContainerFactory supplyContainerFactory =
        maxCarry == null ? null : new UnitSupplyContainerFactory(maxCarry);
    return new UnitTemplate(
        entry.abilities(),
        entry.metersPerSecond(),
        weaponFactory,
        type,
        geometryBounds.bounds(entry.model()),
        supplyContainerFactory,
        entry.hitOffsetZ().getFirst(),
        entry.defenseChance(),
        entry.nameKey(),
        entry.maxHitPoints(),
        entry.statusValue());
  }

  private static WeaponFactory createWeaponFactory(TribesManifest.WeaponSpec spec, boolean legacyDeterministic) {
    float releaseRatio = spec.resolveReleaseRatio(legacyDeterministic);
    return switch (spec) {
      case TribesManifest.InstantHitSpec instant ->
          WeaponFactory.instantHit(instant.hitChance(), instant.range(), releaseRatio);
      case TribesManifest.ThrowingSpec throwing -> {
        TribesManifest.BounceSpecEntry bounceEntry = throwing.bounce();
        BounceSpec bounce =
            bounceEntry == null
                ? null
                : new BounceSpec(
                    bounceEntry.scanRadius(), bounceEntry.bounceChance(), bounceEntry.bouncingMetersPerSecond());
        List<Float> offset = throwing.offset();
        ThrowingWeaponSpec weaponSpec =
            new ThrowingWeaponSpec(
                throwing.tier(), throwing.damage(), offset.get(0), offset.get(1), offset.get(2), bounce);
        yield WeaponFactory.throwing(
            throwing.motion(), weaponSpec, throwing.hitChance(), throwing.range(), releaseRatio);
      }
    };
  }

  private static MagicFactory createMagicFactory(TribesManifest.MagicSpec spec) {
    List<Float> offset = spec.offset();
    MagicCastTiming timing =
        new MagicCastTiming(
            offset.get(0),
            offset.get(1),
            offset.get(2),
            spec.secondsPerAnim(),
            ManifestValidation.evaluateRatio(spec.initRatio()),
            ManifestValidation.evaluateRatio(spec.releaseRatio()));
    return switch (spec) {
      case TribesManifest.StunSpec stun ->
          MagicFactory.stun(timing, stun.hitRadius(), stun.stunTimeClosest(), stun.stunTimeFarthest());
      case TribesManifest.SonicBlastSpec sonic ->
          MagicFactory.sonicBlast(
              timing,
              sonic.hitRadius(),
              sonic.hitChanceClosest(),
              sonic.hitChanceFarthest(),
              sonic.damageClosest(),
              sonic.damageFarthest(),
              sonic.seconds());
      case TribesManifest.PoisonFogSpec poison ->
          MagicFactory.poisonFog(
              timing, poison.hitRadius(), poison.hitChance(), poison.interval(), poison.duration(), poison.damage());
      case TribesManifest.LightningCloudSpec lightning ->
          MagicFactory.lightningCloud(
              timing,
              lightning.secondsToLive(),
              lightning.secondsPerHit(),
              lightning.metersPerSecond(),
              lightning.hitChance(),
              lightning.damage(),
              lightning.height());
    };
  }
}
