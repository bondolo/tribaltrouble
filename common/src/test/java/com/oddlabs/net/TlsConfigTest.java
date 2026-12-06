package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.InvalidKeyException;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.SignatureException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.Set;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509ExtendedKeyManager;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Tests for TLS 1.3 socket configuration and fail-fast server identity checks in [TlsConfig].
@NullMarked
@Timeout(15)
final class TlsConfigTest {
  private static final char[] KEYSTORE_PASSWORD = "tribal-trouble-test".toCharArray();
  private static final String KEYSTORE_RESOURCE = "/com/oddlabs/net/tls-test-keystore.p12";

  @Test
  void systemDefaultClientSocketUsesOnlyTls13AndVerifiesHostname() throws Exception {
    try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket underlying = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        SSLSocket clientSocket =
            TlsConfig.systemDefault().createClientSocket(underlying, "localhost", listener.getLocalPort())) {
      assertArrayEquals(new String[] {"TLSv1.3"}, clientSocket.getEnabledProtocols());
      assertEquals("HTTPS", clientSocket.getSSLParameters().getEndpointIdentificationAlgorithm());
    }
  }

  @Test
  void requireServerIdentitySucceedsWithValidServerKeyStore() throws Exception {
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    try (InputStream input = TlsConfigTest.class.getResourceAsStream(KEYSTORE_RESOURCE)) {
      assertNotNull(input);
      keyStore.load(input, KEYSTORE_PASSWORD);
    }
    KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD);
    SSLContext serverContext = SSLContext.getInstance("TLS");
    serverContext.init(keyManagerFactory.getKeyManagers(), null, new SecureRandom());

    TlsConfig config = TlsConfig.from(serverContext);
    assertSame(config, config.requireServerIdentity());
  }

  @Test
  void requireServerIdentityFailsFastWithoutServerKeys() throws Exception {
    SSLContext clientOnlyContext = SSLContext.getInstance("TLS");
    clientOnlyContext.init(null, null, new SecureRandom());

    assertThrows(IOException.class, () -> TlsConfig.from(clientOnlyContext).requireServerIdentity());
  }

  @Test
  void requireServerIdentityFailsFastWithExpiredServerCertificate() throws Exception {
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    try (InputStream input = TlsConfigTest.class.getResourceAsStream(KEYSTORE_RESOURCE)) {
      assertNotNull(input);
      keyStore.load(input, KEYSTORE_PASSWORD);
    }
    KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD);
    X509ExtendedKeyManager delegate =
        java.util.Arrays.stream(keyManagerFactory.getKeyManagers())
            .filter(X509ExtendedKeyManager.class::isInstance)
            .map(X509ExtendedKeyManager.class::cast)
            .findFirst()
            .orElseThrow();

    X509ExtendedKeyManager expiredKeyManager =
        new X509ExtendedKeyManager() {
          @Override
          public String @Nullable [] getClientAliases(String keyType, Principal @Nullable [] issuers) {
            return delegate.getClientAliases(keyType, issuers);
          }

          @Override
          public @Nullable String chooseClientAlias(
              String @Nullable [] keyType, Principal @Nullable [] issuers, @Nullable Socket socket) {
            return delegate.chooseClientAlias(keyType, issuers, socket);
          }

          @Override
          public String @Nullable [] getServerAliases(String keyType, Principal @Nullable [] issuers) {
            return delegate.getServerAliases(keyType, issuers);
          }

          @Override
          public @Nullable String chooseServerAlias(
              String keyType, Principal @Nullable [] issuers, @Nullable Socket socket) {
            return delegate.chooseServerAlias(keyType, issuers, socket);
          }

          @Override
          public @Nullable String chooseEngineClientAlias(
              String @Nullable [] keyType, Principal @Nullable [] issuers, @Nullable SSLEngine engine) {
            return delegate.chooseEngineClientAlias(keyType, issuers, engine);
          }

          @Override
          public @Nullable String chooseEngineServerAlias(
              String keyType, Principal @Nullable [] issuers, @Nullable SSLEngine engine) {
            return delegate.chooseEngineServerAlias(keyType, issuers, engine);
          }

          @Override
          public X509Certificate @Nullable [] getCertificateChain(String alias) {
            X509Certificate[] chain = delegate.getCertificateChain(alias);
            if (chain == null || chain.length == 0) {
              return chain;
            }
            X509Certificate[] wrapped = chain.clone();
            wrapped[0] = new ExpiredX509Certificate(chain[0]);
            return wrapped;
          }

          @Override
          public @Nullable PrivateKey getPrivateKey(String alias) {
            return delegate.getPrivateKey(alias);
          }
        };

    SSLContext expiredContext = SSLContext.getInstance("TLS");
    expiredContext.init(new KeyManager[] {expiredKeyManager}, null, new SecureRandom());

    IOException error = assertThrows(IOException.class, () -> TlsConfig.from(expiredContext).requireServerIdentity());
    assertInstanceOf(CertificateExpiredException.class, error.getCause());
  }

  private static final class ExpiredX509Certificate extends X509Certificate {
    private final X509Certificate delegate;

    private ExpiredX509Certificate(X509Certificate delegate) {
      this.delegate = delegate;
    }

    @Override
    public void checkValidity() throws CertificateExpiredException {
      throw new CertificateExpiredException("Certificate expired in test");
    }

    @Override
    public void checkValidity(Date date) throws CertificateExpiredException {
      throw new CertificateExpiredException("Certificate expired in test");
    }

    @Override
    public int getVersion() {
      return delegate.getVersion();
    }

    @Override
    public BigInteger getSerialNumber() {
      return delegate.getSerialNumber();
    }

    @Override
    @SuppressWarnings("deprecation")
    public Principal getIssuerDN() {
      return delegate.getIssuerDN();
    }

    @Override
    @SuppressWarnings("deprecation")
    public Principal getSubjectDN() {
      return delegate.getSubjectDN();
    }

    @Override
    public Date getNotBefore() {
      return delegate.getNotBefore();
    }

    @Override
    public Date getNotAfter() {
      return delegate.getNotAfter();
    }

    @Override
    public byte[] getTBSCertificate() throws CertificateEncodingException {
      return delegate.getTBSCertificate();
    }

    @Override
    public byte[] getSignature() {
      return delegate.getSignature();
    }

    @Override
    public String getSigAlgName() {
      return delegate.getSigAlgName();
    }

    @Override
    public String getSigAlgOID() {
      return delegate.getSigAlgOID();
    }

    @Override
    public byte @Nullable [] getSigAlgParams() {
      return delegate.getSigAlgParams();
    }

    @Override
    public boolean @Nullable [] getIssuerUniqueID() {
      return delegate.getIssuerUniqueID();
    }

    @Override
    public boolean @Nullable [] getSubjectUniqueID() {
      return delegate.getSubjectUniqueID();
    }

    @Override
    public boolean @Nullable [] getKeyUsage() {
      return delegate.getKeyUsage();
    }

    @Override
    public int getBasicConstraints() {
      return delegate.getBasicConstraints();
    }

    @Override
    public byte[] getEncoded() throws CertificateEncodingException {
      return delegate.getEncoded();
    }

    @Override
    public void verify(PublicKey key)
        throws CertificateException,
            NoSuchAlgorithmException,
            InvalidKeyException,
            NoSuchProviderException,
            SignatureException {
      delegate.verify(key);
    }

    @Override
    public void verify(PublicKey key, String sigProvider)
        throws CertificateException,
            NoSuchAlgorithmException,
            InvalidKeyException,
            NoSuchProviderException,
            SignatureException {
      delegate.verify(key, sigProvider);
    }

    @Override
    public String toString() {
      return delegate.toString();
    }

    @Override
    public PublicKey getPublicKey() {
      return delegate.getPublicKey();
    }

    @Override
    public boolean hasUnsupportedCriticalExtension() {
      return delegate.hasUnsupportedCriticalExtension();
    }

    @Override
    public @Nullable Set<String> getCriticalExtensionOIDs() {
      return delegate.getCriticalExtensionOIDs();
    }

    @Override
    public @Nullable Set<String> getNonCriticalExtensionOIDs() {
      return delegate.getNonCriticalExtensionOIDs();
    }

    @Override
    public byte @Nullable [] getExtensionValue(String oid) {
      return delegate.getExtensionValue(oid);
    }
  }
}
