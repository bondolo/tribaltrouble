module com.oddlabs.common {
  requires transitive org.joml;
  requires transitive com.fasterxml.jackson.annotation;
  requires io.micronaut.micronaut_core;
  requires io.micronaut.micronaut_json_core;
  requires io.micronaut.serde.micronaut_serde_api;
  requires static java.compiler;
  requires static org.jspecify;
  requires java.logging;

  exports com.oddlabs.geometry;
  exports com.oddlabs.geometry.gltf to
      com.oddlabs.tools,
      com.oddlabs.tt.engine,
      com.oddlabs.tt.client,
      io.micronaut.micronaut_core;
  exports com.oddlabs.geometry.manifest to
      com.oddlabs.tt.base,
      com.oddlabs.tools,
      io.micronaut.micronaut_core;
  exports com.oddlabs.matchmaking;
  exports com.oddlabs.matchmaking.wire to
      com.oddlabs.tt.net,
      com.oddlabs.server,
      io.micronaut.micronaut_core;
  exports com.oddlabs.net;
  exports com.oddlabs.procedural;
  exports com.oddlabs.router;
  exports com.oddlabs.router.wire to
      com.oddlabs.tt.net,
      io.micronaut.micronaut_core;
  exports com.oddlabs.util;
}
