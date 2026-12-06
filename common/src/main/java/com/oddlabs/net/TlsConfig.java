package com.oddlabs.net;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/// Supplies TLS 1.3 sockets and server identity validation using operator-configured key and trust material.
public final class TlsConfig {
  private static final String TLS_1_3 = "TLSv1.3";
  private static final String HOSTNAME_VERIFICATION = "HTTPS";
  private static final ByteBuffer EMPTY_BUFFER = ByteBuffer.allocate(0).asReadOnlyBuffer();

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

  /// Uses the JVM's default stores and verifies fail-fast that server key material can negotiate TLS 1.3.
  public static TlsConfig systemDefaultServer() throws IOException {
    return systemDefault().requireServerIdentity();
  }

  /// Uses the given context's key and trust managers for connections.
  public static TlsConfig from(SSLContext sslContext) {
    return new TlsConfig(sslContext);
  }

  /// Verifies that this configuration can present a valid server identity during a TLS 1.3 handshake.
  public TlsConfig requireServerIdentity() throws IOException {
    SSLEngine server = sslContext.createSSLEngine();
    server.setUseClientMode(false);
    SSLParameters serverParams = server.getSSLParameters();
    serverParams.setProtocols(new String[] {TLS_1_3});
    server.setSSLParameters(serverParams);

    SSLEngine client = sslContext.createSSLEngine("localhost", 443);
    client.setUseClientMode(true);
    SSLParameters clientParams = client.getSSLParameters();
    clientParams.setProtocols(new String[] {TLS_1_3});
    client.setSSLParameters(clientParams);

    try {
      client.beginHandshake();
      server.beginHandshake();

      ByteBuffer c2s = ByteBuffer.allocate(client.getSession().getPacketBufferSize());
      ByteBuffer s2c = ByteBuffer.allocate(server.getSession().getPacketBufferSize());
      ByteBuffer emptyApp = ByteBuffer.allocate(0);

      client.wrap(EMPTY_BUFFER, c2s);
      c2s.flip();

      server.unwrap(c2s, emptyApp);
      boolean producedServerHello = false;
      while (server.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_TASK
          || server.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
        if (server.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_TASK) {
          Runnable task;
          while ((task = server.getDelegatedTask()) != null) {
            task.run();
          }
        } else {
          s2c.clear();
          SSLEngineResult result = server.wrap(EMPTY_BUFFER, s2c);
          if (result.bytesProduced() > 0) {
            producedServerHello = true;
          }
        }
      }
      if (!producedServerHello) {
        throw new SSLException("TLS server engine did not produce a TLSv1.3 ServerHello");
      }
      SSLSession handshakeSession = server.getHandshakeSession();
      Certificate[] localCertificates =
          handshakeSession != null
              ? handshakeSession.getLocalCertificates()
              : server.getSession().getLocalCertificates();
      if (localCertificates == null || localCertificates.length == 0) {
        throw new SSLException("TLS server engine did not present a server certificate");
      }
      for (Certificate certificate : localCertificates) {
        if (certificate instanceof X509Certificate x509) {
          x509.checkValidity();
        }
      }
      return this;
    } catch (SSLException e) {
      throw new IOException("TLS server identity is not configured or cannot negotiate TLSv1.3", e);
    } catch (CertificateException e) {
      throw new IOException("TLS server certificate is expired or not yet valid", e);
    } finally {
      server.closeOutbound();
      client.closeOutbound();
    }
  }

  SSLSocket createClientSocket(Socket underlying, String peerHost, int peerPort) throws IOException {
    SSLSocket socket = (SSLSocket) sslContext.getSocketFactory().createSocket(underlying, peerHost, peerPort, true);
    socket.setUseClientMode(true);
    SSLParameters parameters = socket.getSSLParameters();
    parameters.setProtocols(new String[] {TLS_1_3});
    parameters.setEndpointIdentificationAlgorithm(HOSTNAME_VERIFICATION);
    socket.setSSLParameters(parameters);
    return socket;
  }

  SSLSocket createServerSocket(Socket underlying) throws IOException {
    SSLSocket socket = (SSLSocket) sslContext.getSocketFactory().createSocket(underlying, null, true);
    socket.setUseClientMode(false);
    SSLParameters parameters = socket.getSSLParameters();
    parameters.setProtocols(new String[] {TLS_1_3});
    socket.setSSLParameters(parameters);
    return socket;
  }
}
