package com.oddlabs.tt.simulation.model;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link SimulationData} manifest bundle loading.
@NullMarked
final class SimulationDataTest {

  @Test
  void loadReturnsFreshBundlesWithAllComponents() throws IOException {
    SimulationData first = SimulationData.load();
    SimulationData second = SimulationData.load();

    assertNotSame(first, second);
    assertNotSame(first.geometryBounds(), second.geometryBounds());
    assertNotSame(first.tribeData(), second.tribeData());
    assertNotSame(first.rules(), second.rules());
    assertNotSame(first.supplyGeometry(), second.supplyGeometry());
    assertNotNull(first.geometryBounds());
    assertNotNull(first.tribeData());
    assertNotNull(first.rules());
    assertNotNull(first.supplyGeometry());
    assertSame(first.tribeData().buildingFootprints(), first.buildingFootprints());
  }
}
