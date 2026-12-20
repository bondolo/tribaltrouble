package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import java.util.List;

/// Asset-backed bounding boxes for tribe buildings and units loaded from `geometry-bounds.json`.
final class TribeGeometry {
  record BuildingBounds(List<FixedBounds> built, List<FixedBounds> halfbuilt, List<FixedBounds> start) {}

  record UnitBounds(List<FixedBounds> bounds) {}

  final BuildingBounds vikingQuarters;
  final BuildingBounds vikingArmory;
  final BuildingBounds vikingTower;

  final BuildingBounds nativeQuarters;
  final BuildingBounds nativeArmory;
  final BuildingBounds nativeTower;

  final UnitBounds vikingWarrior;
  final UnitBounds vikingPeon;
  final UnitBounds vikingChieftain;

  final UnitBounds nativeWarrior;
  final UnitBounds nativePeon;
  final UnitBounds nativeChieftain;

  TribeGeometry(GeometryBounds geometry) {
    this.vikingQuarters = building(geometry, "vikings/quarters");
    this.vikingArmory = building(geometry, "vikings/armory");
    this.vikingTower = building(geometry, "vikings/tower");

    this.nativeQuarters = building(geometry, "natives/quarters");
    this.nativeArmory = building(geometry, "natives/armory");
    this.nativeTower = building(geometry, "natives/tower");

    this.vikingWarrior = unit(geometry, "vikings/warrior");
    this.vikingPeon = unit(geometry, "vikings/peon");
    this.vikingChieftain = unit(geometry, "vikings/chieftain");

    this.nativeWarrior = unit(geometry, "natives/warrior");
    this.nativePeon = unit(geometry, "natives/peon");
    this.nativeChieftain = unit(geometry, "natives/chieftain");
  }

  private static BuildingBounds building(GeometryBounds geometry, String prefix) {
    return new BuildingBounds(
        geometry.bounds(prefix + "/built"), geometry.bounds(prefix + "/halfbuilt"), geometry.bounds(prefix + "/start"));
  }

  private static UnitBounds unit(GeometryBounds geometry, String id) {
    return new UnitBounds(geometry.bounds(id));
  }
}
