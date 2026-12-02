package com.oddlabs.matchservlet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.util.PasswordHashLimiter;
import com.oddlabs.util.PasswordHasher;
import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.client.BlockingHttpClient;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// Integration tests for Flyway migrations, account registration, and authentication endpoints.
@MicronautTest
final class LoginControllerTest {
  @Inject
  @Client("/")
  private HttpClient httpClient;

  @Inject private DataSource dataSource;

  @Inject private AuthTokenSigner tokenSigner;

  @Inject private PasswordHashGate passwordHashGate;

  @Inject private PasswordHashLimiterConfig hashLimiterConfig;

  @Inject
  @Named(TaskExecutors.BLOCKING)
  private ExecutorService blockingExecutor;

  private BlockingHttpClient client;

  @BeforeEach
  void setUp() {
    client = httpClient.toBlocking();
  }

  private void assertValidToken(byte[] responseBytes, String expectedUsername) throws IOException {
    DataInputStream in = new DataInputStream(new ByteArrayInputStream(responseBytes));
    long timestamp = in.readLong();
    int sigLength = in.readInt();
    byte[] sig = in.readNBytes(sigLength);
    assertTrue(timestamp > 0);
    assertTrue(sigLength > 0);
    assertTrue(tokenSigner.verifyToken(expectedUsername, timestamp, sig));
  }

  @Test
  void flywayMigrationPopulatesSchemaAndSettings() throws SQLException {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT value FROM settings WHERE property = ?")) {
      stmt.setString(1, "revision");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals("1116", rs.getString("value"));
      }
      stmt.setString(1, "max_profiles");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals("5", rs.getString("value"));
      }
    }
  }

  @Test
  void pooledSqliteConnectionsUseBusyTimeout() throws SQLException {
    try (Connection conn = dataSource.getConnection();
        Statement statement = conn.createStatement();
        ResultSet result = statement.executeQuery("PRAGMA busy_timeout")) {
      assertTrue(result.next());
      assertEquals(5_000, result.getInt(1));
    }
  }

  @Test
  void registrationUsesVirtualBlockingExecutor() throws Exception {
    ExecuteOn executeOn =
        LoginController.class
            .getDeclaredMethod("register", HttpRequest.class, Map.class)
            .getAnnotation(ExecuteOn.class);

    assertNotNull(executeOn);
    assertEquals(TaskExecutors.BLOCKING, executeOn.value());
    assertTrue(blockingExecutor.submit(() -> Thread.currentThread().isVirtual()).get(5, TimeUnit.SECONDS));
  }

  @Test
  void limiterConfigurationUsesDefaultsAndAllowsZeroPending() {
    PasswordHashLimiterConfig defaults = new PasswordHashLimiterConfig(null, null, 5_000);
    PasswordHashLimiterConfig zeroPending = new PasswordHashLimiterConfig(1, 0, 5_000);

    assertEquals(PasswordHashLimiter.DEFAULT_MAX_CONCURRENT, defaults.resolvedMaxConcurrent());
    assertEquals(PasswordHashLimiter.DEFAULT_MAX_PENDING, defaults.resolvedMaxPending());
    assertEquals(0, zeroPending.resolvedMaxPending());
    assertEquals(0, hashLimiterConfig.resolvedMaxPending());
  }

  @Test
  void saturatedRegistrationReturnsBusyAndDoesNotBlockGraphRequests() throws Exception {
    PasswordHashGate.Gate gate = passwordHashGate.blockNextHash();
    AtomicReference<HttpResponse<byte[]>> firstResponse = new AtomicReference<>();
    AtomicReference<Throwable> firstFailure = new AtomicReference<>();
    Map<String, String> firstForm =
        Map.of("username", "helduser", "password", "secretpass", "email", "held@example.com");
    HttpRequest<?> firstRequest =
        HttpRequest.POST("/matchservlet/login", firstForm).contentType(MediaType.APPLICATION_FORM_URLENCODED);
    Thread registrationThread =
        Thread.startVirtualThread(() -> {
          try {
            firstResponse.set(client.exchange(firstRequest, byte[].class));
          } catch (Throwable e) {
            firstFailure.set(e);
          }
        });

    try {
      assertTrue(gate.awaitStarted());
      HikariDataSource hikariDataSource = dataSource.unwrap(HikariDataSource.class);
      assertEquals(0, hikariDataSource.getHikariPoolMXBean().getActiveConnections());
      Map<String, String> secondForm =
          Map.of("username", "busyuser", "password", "secretpass", "email", "busy@example.com");
      HttpRequest<?> secondRequest =
          HttpRequest.POST("/matchservlet/login", secondForm).contentType(MediaType.APPLICATION_FORM_URLENCODED);
      HttpClientResponseException busy =
          assertThrows(HttpClientResponseException.class, () -> client.exchange(secondRequest, byte[].class));

      assertEquals(HttpStatus.SERVICE_UNAVAILABLE, busy.getStatus());
      assertEquals("1", busy.getResponse().getHeaders().get(HttpHeaders.RETRY_AFTER));
      assertEquals("SERVER_BUSY", busy.getResponse().getBody(String.class).orElseThrow());

      CountDownLatch graphCompleted = new CountDownLatch(1);
      AtomicReference<HttpResponse<byte[]>> graphResponse = new AtomicReference<>();
      AtomicReference<Throwable> graphFailure = new AtomicReference<>();
      Thread graphThread =
          Thread.startVirtualThread(() -> {
            try {
              graphResponse.set(client.exchange(HttpRequest.GET("/graphservlet/graph?game_id=0"), byte[].class));
            } catch (Throwable e) {
              graphFailure.set(e);
            } finally {
              graphCompleted.countDown();
            }
          });
      try {
        assertTrue(graphCompleted.await(5, TimeUnit.SECONDS));
        assertNull(graphFailure.get());
        assertEquals(HttpStatus.OK, graphResponse.get().getStatus());
      } finally {
        gate.release();
        graphThread.join(5_000);
      }
    } finally {
      gate.release();
      registrationThread.join(10_000);
    }

    assertFalse(registrationThread.isAlive());
    assertNull(firstFailure.get());
    assertEquals(HttpStatus.OK, firstResponse.get().getStatus());
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT count(*) FROM registrations WHERE username IN (?, ?)")) {
      stmt.setString(1, "helduser");
      stmt.setString(2, "busyuser");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(1, rs.getInt(1));
      }
    }
  }

  @Test
  void accountCreationStoresHashedPasswordAndReturnsToken() throws Exception {
    Map<String, String> form =
        Map.of(
            "username", "testuser",
            "password", "secretpass",
            "email", "test@oddlabs.com");
    HttpRequest<?> registerReq =
        HttpRequest.POST("/matchservlet/login", form).contentType(MediaType.APPLICATION_FORM_URLENCODED);
    HttpResponse<byte[]> registerRes = client.exchange(registerReq, byte[].class);
    assertEquals(HttpStatus.OK, registerRes.getStatus());
    assertNotNull(registerRes.body());
    assertValidToken(registerRes.body(), "testuser");

    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT email, password FROM registrations WHERE username = ?")) {
      stmt.setString(1, "testuser");
      try (ResultSet rs = stmt.executeQuery()) {
        assertTrue(rs.next());
        assertEquals("test@oddlabs.com", rs.getString("email"));
        String storedHash = rs.getString("password");
        assertNotNull(storedHash);
        assertTrue(storedHash.startsWith("$pbkdf2-sha256$"));
        assertTrue(PasswordHasher.verify("secretpass", storedHash));
      }
    }
  }

  @Test
  void duplicateRegistrationReturns403() {
    Map<String, String> form1 =
        Map.of(
            "username", "dupuser",
            "password", "pass123",
            "email", "dup@oddlabs.com");
    client.exchange(
        HttpRequest.POST("/matchservlet/login", form1).contentType(MediaType.APPLICATION_FORM_URLENCODED),
        byte[].class);

    Map<String, String> form2 =
        Map.of(
            "username", "dupuser",
            "password", "otherpass",
            "email", "dup2@oddlabs.com");
    HttpClientResponseException ex =
        assertThrows(
            HttpClientResponseException.class,
            () ->
                client.exchange(
                    HttpRequest.POST("/matchservlet/login", form2).contentType(MediaType.APPLICATION_FORM_URLENCODED),
                    String.class));
    assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    assertEquals("USERNAME_ERROR_ALREADY_EXISTS", ex.getResponse().getBody(String.class).orElse(""));
  }

  @Test
  void validationFailuresReturnAppropriateError() {
    Map<String, String> tooShort =
        Map.of(
            "username", "a",
            "password", "pass123",
            "email", "short@oddlabs.com");
    HttpClientResponseException ex1 =
        assertThrows(
            HttpClientResponseException.class,
            () ->
                client.exchange(
                    HttpRequest.POST("/matchservlet/login", tooShort)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED),
                    String.class));
    assertEquals("USERNAME_ERROR_TOO_SHORT", ex1.getResponse().getBody(String.class).orElse(""));

    Map<String, String> tooLong =
        Map.of(
            "username", "verylongusernamethatexceedstwenty",
            "password", "pass123",
            "email", "long@oddlabs.com");
    HttpClientResponseException ex2 =
        assertThrows(
            HttpClientResponseException.class,
            () ->
                client.exchange(
                    HttpRequest.POST("/matchservlet/login", tooLong).contentType(MediaType.APPLICATION_FORM_URLENCODED),
                    String.class));
    assertEquals("USERNAME_ERROR_TOO_LONG", ex2.getResponse().getBody(String.class).orElse(""));

    Map<String, String> invalidChars =
        Map.of(
            "username", "user with space",
            "password", "pass123",
            "email", "space@oddlabs.com");
    HttpClientResponseException ex3 =
        assertThrows(
            HttpClientResponseException.class,
            () ->
                client.exchange(
                    HttpRequest.POST("/matchservlet/login", invalidChars)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED),
                    String.class));
    assertEquals("USERNAME_ERROR_INVALID_CHARACTERS", ex3.getResponse().getBody(String.class).orElse(""));

    Map<String, String> invalidEmail =
        Map.of(
            "username", "bademailuser",
            "password", "pass123",
            "email", "notanemail");
    HttpClientResponseException ex4 =
        assertThrows(
            HttpClientResponseException.class,
            () ->
                client.exchange(
                    HttpRequest.POST("/matchservlet/login", invalidEmail)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED),
                    String.class));
    assertEquals("USER_ERROR_INVALID_EMAIL", ex4.getResponse().getBody(String.class).orElse(""));
  }
}
