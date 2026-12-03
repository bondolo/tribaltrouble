package com.oddlabs.net;

import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;

/// Supplies TLS 1.3 engines for non-blocking connections using operator-configured key and trust material.
public final class TlsConfig {
  private static final String TLS_1_3 = "TLSv1.3";
  private static final String HOSTNAME_VERIFICATION = "HTTPS";

  private final SSLContext sslContext;

  private TlsConfig(SSLContext sslContext) {
    this.sslContext = sslContext;
  }

  /// Uses the JVM's default key and trust stores, configured with the standard `javax.net.ssl` properties.
  public static TlsConfig systemDefault() throws IOException {
    try {
      return new TlsConfig(SSLContext.getDefault());
    } catch (NoSuchAlgorithmException e) {
      throw new IOException("Unable to initialize the default TLS context", e);
    }
  }

  /// Uses the given context's key and trust managers for connections.
  public static TlsConfig from(SSLContext sslContext) {
    return new TlsConfig(sslContext);
  }

  SSLEngine createClientEngine(String peerHost, int peerPort) {
    SSLEngine engine = sslContext.createSSLEngine(peerHost, peerPort);
    engine.setUseClientMode(true);
    SSLParameters parameters = engine.getSSLParameters();
    parameters.setProtocols(new String[] {TLS_1_3});
    parameters.setEndpointIdentificationAlgorithm(HOSTNAME_VERIFICATION);
    engine.setSSLParameters(parameters);
    return engine;
  }

  SSLEngine createServerEngine() {
    SSLEngine engine = sslContext.createSSLEngine();
    engine.setUseClientMode(false);
    SSLParameters parameters = engine.getSSLParameters();
    parameters.setProtocols(new String[] {TLS_1_3});
    engine.setSSLParameters(parameters);
    return engine;
  }
}
