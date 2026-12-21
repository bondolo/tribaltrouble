package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.global.AppConfig;
import java.io.IOException;

/// Immutable bundle of static simulation data loaded once at an application or test composition root.
public final class SimulationData {
  private final GeometryBounds geometryBounds;
  private final TribeData tribeData;
  private final SupplyGeometry supplyGeometry;

  private SimulationData(GeometryBounds geometryBounds, TribeData tribeData, SupplyGeometry supplyGeometry) {
    this.geometryBounds = geometryBounds;
    this.tribeData = tribeData;
    this.supplyGeometry = supplyGeometry;
  }

  /// Loads a fresh {@link SimulationData} bundle from packaged classpath manifests.
  public static SimulationData load() throws IOException {
    GeometryBounds geometryBounds = GeometryBounds.load();
    TribesManifest tribesManifest = TribesManifest.load();
    return fromManifests(tribesManifest, geometryBounds, AppConfig.LEGACY_DETERMINISTIC);
  }

  /// Constructs a {@link SimulationData} bundle backed by the provided manifests and determinism mode.
  static SimulationData fromManifests(
      TribesManifest tribesManifest, GeometryBounds geometryBounds, boolean legacyDeterministic) {
    return new SimulationData(
        geometryBounds,
        TribeData.fromManifest(tribesManifest, geometryBounds, legacyDeterministic),
        new SupplyGeometry(geometryBounds));
  }

  public GeometryBounds geometryBounds() {
    return geometryBounds;
  }

  public TribeData tribeData() {
    return tribeData;
  }

  SupplyGeometry supplyGeometry() {
    return supplyGeometry;
  }
}
