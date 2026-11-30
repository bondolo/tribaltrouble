/// Shared database schema and SQL script initialization for matchmaking services.
module com.oddlabs.matchdb {
  requires transitive java.sql;
  requires static org.jspecify;

  exports com.oddlabs.matchdb;
}
