package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.simulation.landscape.BuildingFootprints;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest;
import java.io.IOException;
import java.util.List;

/// Immutable bundle of static simulation data loaded once at an application or test composition root.
public final class SimulationData {
  private final GeometryBounds geometryBounds;
  private final TribeData tribeData;
  private final SimulationRules rules;
  private final SupplyGeometry supplyGeometry;

  private SimulationData(
      GeometryBounds geometryBounds, TribeData tribeData, SimulationRules rules, SupplyGeometry supplyGeometry) {
    this.geometryBounds = geometryBounds;
    this.tribeData = tribeData;
    this.rules = rules;
    this.supplyGeometry = supplyGeometry;
  }

  /// Loads a fresh {@link SimulationData} bundle from packaged classpath manifests.
  public static SimulationData load() throws IOException {
    GeometryBounds geometryBounds = GeometryBounds.load();
    TribesManifest tribesManifest = TribesManifest.load();
    RulesManifest rulesManifest = RulesManifest.load();
    return fromManifests(tribesManifest, rulesManifest, geometryBounds, AppConfig.LEGACY_DETERMINISTIC);
  }

  /// Constructs a {@link SimulationData} bundle backed by the provided manifests and determinism mode.
  static SimulationData fromManifests(
      TribesManifest tribesManifest,
      RulesManifest rulesManifest,
      GeometryBounds geometryBounds,
      boolean legacyDeterministic) {
    return new SimulationData(
        geometryBounds,
        TribeData.fromManifest(tribesManifest, geometryBounds, legacyDeterministic),
        SimulationRules.fromManifest(rulesManifest),
        new SupplyGeometry(geometryBounds));
  }

  public GeometryBounds geometryBounds() {
    return geometryBounds;
  }

  public TribeData tribeData() {
    return tribeData;
  }

  public BuildingFootprints buildingFootprints() {
    return tribeData.buildingFootprints();
  }

  public SimulationRules rules() {
    return rules;
  }

  public List<FixedBounds> supplyBounds(SupplyType type) {
    return supplyGeometry.boundsFor(type);
  }

  SupplyGeometry supplyGeometry() {
    return supplyGeometry;
  }
}
