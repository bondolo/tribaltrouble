module com.oddlabs.tt.net {
  requires com.oddlabs.common;
  requires com.oddlabs.tt.base;
  requires transitive com.oddlabs.tt.simulation;
  requires transitive com.oddlabs.tt.ai;
  requires io.micronaut.micronaut_core;
  requires io.micronaut.serde.micronaut_serde_api;
  requires static java.compiler;
  requires static org.jspecify;
  requires java.logging;

  exports com.oddlabs.tt.net;

  provides com.oddlabs.tt.base.global.PropertiesSerializer with
      com.oddlabs.tt.net.AccountSettings;
}
