package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.GeometryBounds;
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
    return fromGeometryBounds(GeometryBounds.load());
  }

  /// Constructs a {@link SimulationData} bundle backed by the provided `geometryBounds`.
  public static SimulationData fromGeometryBounds(GeometryBounds geometryBounds) {
    return new SimulationData(geometryBounds, new TribeData(geometryBounds), new SupplyGeometry(geometryBounds));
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
