package com.oddlabs.routerserver;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.net.TlsConfig;
import java.io.IOException;
import java.security.SecureRandom;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Tests for fail-fast TLS startup checks in [RouterServer].
@NullMarked
@Timeout(15)
final class RouterServerTest {

  @Test
  void runFailsFastWithoutServerTlsIdentity() throws Exception {
    SSLContext clientOnly = SSLContext.getInstance("TLS");
    clientOnly.init(null, null, new SecureRandom());

    assertThrows(IOException.class, () -> RouterServer.run(TlsConfig.from(clientOnly)));
  }

  @Test
  void runRejectsInvalidPreAuthLimitSystemProperties() throws Exception {
    SSLContext clientOnly = SSLContext.getInstance("TLS");
    clientOnly.init(null, null, new SecureRandom());
    TlsConfig tlsConfig = TlsConfig.from(clientOnly);

    String[] propertyNames = {"tribaltrouble.router.maxPreAuthClients", "tribaltrouble.router.maxPreAuthPerIp"};
    String[] invalidValues = {"0", "-1", "abc"};
    for (String propertyName : propertyNames) {
      for (String invalidValue : invalidValues) {
        String previous = System.getProperty(propertyName);
        System.setProperty(propertyName, invalidValue);
        try {
          assertThrows(IllegalArgumentException.class, () -> RouterServer.run(tlsConfig));
        } finally {
          if (previous == null) {
            System.clearProperty(propertyName);
          } else {
            System.setProperty(propertyName, previous);
          }
        }
      }
    }
  }
}
