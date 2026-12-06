package com.oddlabs.routerserver;

import com.oddlabs.matchserver.DBUtils;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.TlsConfig;
import com.oddlabs.router.Router;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/// Standalone entry point running the network packet router server.
public final class RouterServer {
  private static final String MAX_PRE_AUTH_CLIENTS_PROPERTY = "tribaltrouble.router.maxPreAuthClients";
  private static final String MAX_PRE_AUTH_PER_IP_PROPERTY = "tribaltrouble.router.maxPreAuthPerIp";
  private static final Logger logger = Logger.getLogger("com.oddlabs.router.Router");

  static {
    try {
      Handler fh = new FileHandler("logs/router.%g.log", 10 * 1024 * 1024, 50);
      fh.setFormatter(new SimpleFormatter());
      logger.addHandler(fh);
      logger.setLevel(Level.ALL);
    } catch (Exception e) {
      logger.log(Level.SEVERE, "Failed to configure file logger", e);
    }
  }

  static void run(TlsConfig tlsConfig) throws IOException {
    int maxPreAuthClients =
        Utils.positiveSystemProperty(MAX_PRE_AUTH_CLIENTS_PROPERTY, Router.DEFAULT_MAX_PRE_AUTH_CLIENTS);
    int maxPreAuthPerIp =
        Utils.positiveSystemProperty(MAX_PRE_AUTH_PER_IP_PROPERTY, Router.DEFAULT_MAX_PRE_AUTH_PER_IP);
    tlsConfig.requireServerIdentity();
    try (NetworkSelector network = new NetworkSelector(tlsConfig);
        Router router = new Router(network, logger, maxPreAuthClients, maxPreAuthPerIp)) {
      logger.info("Router started.");
      while (true) {
        long timeout = router.getNextTimeout();
        network.tickBlocking(timeout);
        router.process();
      }
    }
  }

  private static void postPanic() {
    try (DBUtils database = DBUtils.connect(DBUtils.DEFAULT_SQLITE_URL, null, null)) {
      database.postSystemMessage("elias, xar, jacob, thufir: Router crashed!");
    } catch (Throwable t) {
      logger.throwing("Router", "postPanic", t);
    }
  }

  static void main(String... args) {
    try {
      run(TlsConfig.systemDefaultServer());
    } catch (Throwable t) {
      logger.throwing("Router", "main", t);
      postPanic();
      System.exit(1);
    }
  }
}
