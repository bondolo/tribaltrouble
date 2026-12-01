/** Standalone servers for matchmaking and router forwarding. */
module com.oddlabs.server {
  requires com.oddlabs.common;
  requires com.oddlabs.matchdb;
  requires com.oddlabs.tt.base;
  requires java.sql;
  requires java.naming;
  requires java.logging;
  requires static org.jspecify;
  requires org.xerial.sqlitejdbc;

  exports com.oddlabs.matchserver;
  exports com.oddlabs.routerserver;
}
