package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.TlsConfig;
import com.oddlabs.router.Router;
import com.oddlabs.router.RouterEvent;
import com.oddlabs.router.SessionID;
import com.oddlabs.router.SessionInfo;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Covers the local router connection used by a single-player game session.
@Timeout(15)
final class RouterClientTest {
  @Test
  void localRouterClientCompletesSessionWithoutTlsIdentity() throws Exception {
    SSLContext sslContext = SSLContext.getInstance("TLS");
    sslContext.init(new KeyManager[0], null, null);
    try (NetworkSelector network = new NetworkSelector(new NotDeterministic(), TlsConfig.from(sslContext));
        Router router = new Router(network, Utils.getLoopbackAddress(), 0, Logger.getAnonymousLogger(), null)) {
      AtomicReference<RouterEvent.Start> start = new AtomicReference<>();
      AtomicReference<Exception> error = new AtomicReference<>();
      RouterClient client =
          new RouterClient(
              network,
              new RouterHandler() {
                @Override
                public void handleRouterEvent(RouterEvent event) {
                  if (event instanceof RouterEvent.Start startEvent) {
                    start.set(startEvent);
                  }
                }

                @Override
                public void routerFailed(Exception e) {
                  error.set(e);
                }

                @Override
                public void routerClosed() {
                  error.set(new IOException("Router closed the connection"));
                }
              },
              router.getPort());
      client.connect(new SessionID(1L), new SessionInfo(1, 60), 0);

      long deadline = System.nanoTime() + 5_000_000_000L;
      while (start.get() == null && error.get() == null && System.nanoTime() < deadline) {
        network.tick();
        router.process();
        Thread.sleep(1);
      }

      assertNull(error.get());
      assertInstanceOf(RouterEvent.Start.class, start.get());
      client.close();
    }
  }
}
