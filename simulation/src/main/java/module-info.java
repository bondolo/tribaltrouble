module com.oddlabs.tt.simulation {
  requires transitive com.oddlabs.common;
  requires transitive com.oddlabs.tt.base;
  requires transitive org.joml;
  requires io.micronaut.micronaut_core;
  requires io.micronaut.serde.micronaut_serde_api;
  requires static java.compiler;
  requires static org.jspecify;

  exports com.oddlabs.tt.simulation;
  exports com.oddlabs.tt.simulation.landscape;
  exports com.oddlabs.tt.simulation.model;
  exports com.oddlabs.tt.simulation.model.manifest to
      io.micronaut.micronaut_core;
  exports com.oddlabs.tt.simulation.model.weapon;
  exports com.oddlabs.tt.simulation.pathfinder;
  exports com.oddlabs.tt.simulation.player;
  exports com.oddlabs.tt.simulation.trigger;
}
