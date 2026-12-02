package com.oddlabs.matchservlet;

import com.oddlabs.matchdb.RegistrationConstraints;
import com.oddlabs.util.PasswordHashLimiter;
import com.oddlabs.util.PasswordHashOverloadedException;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/// Controller handling user registration requests for matchmaking.
@Controller("/matchservlet")
public final class LoginController {
  private static final String ERR_TOO_SHORT = "USERNAME_ERROR_TOO_SHORT";
  private static final String ERR_TOO_LONG = "USERNAME_ERROR_TOO_LONG";
  private static final String ERR_INVALID_CHARS = "USERNAME_ERROR_INVALID_CHARACTERS";
  private static final String ERR_INVALID_EMAIL = "USER_ERROR_INVALID_EMAIL";
  private static final String ERR_ALREADY_EXISTS = "USERNAME_ERROR_ALREADY_EXISTS";
  private static final String ERR_SERVER_BUSY = "SERVER_BUSY";
  private static final String RETRY_AFTER_SECONDS = "1";
  private static final long OVERLOAD_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
  private static final Logger logger = Logger.getLogger(LoginController.class.getName());

  private final DataSource dataSource;
  private final AuthTokenSigner tokenSigner;
  private final PasswordHashLimiter hashLimiter;
  private final AtomicLong lastOverloadLogNanos = new AtomicLong(Long.MIN_VALUE);

  LoginController(DataSource dataSource, AuthTokenSigner tokenSigner, PasswordHashLimiter hashLimiter) {
    this.dataSource = dataSource;
    this.tokenSigner = tokenSigner;
    this.hashLimiter = hashLimiter;
  }

  @Post(
      value = "/login",
      consumes = MediaType.APPLICATION_FORM_URLENCODED,
      produces = MediaType.APPLICATION_OCTET_STREAM)
  @ExecuteOn(TaskExecutors.BLOCKING)
  HttpResponse<?> register(HttpRequest<?> request, @Nullable @Body Map<String, String> body) {
    assert Thread.currentThread().isVirtual();
    String username = getParam(request, body, "username");
    String password = getParam(request, body, "password");
    String email = getParam(request, body, "email");

    if (username == null || password == null || email == null) {
      return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_TOO_SHORT);
    }

    try (Connection conn = dataSource.getConnection()) {
      int minUsernameLength = getIntSetting(conn, "min_username_length", 2);
      int maxUsernameLength = getIntSetting(conn, "max_username_length", 20);
      String allowedChars = getSetting(conn, "allowed_chars", "");

      if (username.length() < minUsernameLength) {
        return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_TOO_SHORT);
      }
      if (username.length() > maxUsernameLength) {
        return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_TOO_LONG);
      }
      if (!UserValidation.checkChars(username, allowedChars)) {
        return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_INVALID_CHARS);
      }
      if (!UserValidation.isValidEmail(email) || !UserValidation.checkChars(email, allowedChars)) {
        return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_INVALID_EMAIL);
      }

      try (PreparedStatement stmt =
          conn.prepareStatement("SELECT count(*) FROM registrations WHERE lower(username) = lower(?)")) {
        stmt.setString(1, username);
        try (ResultSet rs = stmt.executeQuery()) {
          if (rs.next() && rs.getInt(1) > 0) {
            return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_ALREADY_EXISTS);
          }
        }
      }

    } catch (SQLException e) {
      return HttpResponse.serverError(e.getMessage());
    }

    String passwordHash;
    try {
      passwordHash = hashLimiter.hash(password);
    } catch (PasswordHashOverloadedException e) {
      logOverload();
      return HttpResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
          .contentType(MediaType.TEXT_PLAIN)
          .body(ERR_SERVER_BUSY);
    }

    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement(
                "INSERT INTO registrations (username, password, email) "
                    + "SELECT ?, ?, ? WHERE NOT EXISTS "
                    + "(SELECT 1 FROM registrations R WHERE lower(R.username) = lower(?))")) {
      stmt.setString(1, username);
      stmt.setString(2, passwordHash);
      stmt.setString(3, email);
      stmt.setString(4, username);
      try {
        if (stmt.executeUpdate() == 0) {
          return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_ALREADY_EXISTS);
        }
      } catch (SQLException e) {
        if (RegistrationConstraints.isUsernameUniqueViolation(e)) {
          return HttpResponse.status(HttpStatus.FORBIDDEN).contentType(MediaType.TEXT_PLAIN).body(ERR_ALREADY_EXISTS);
        }
        throw e;
      }
    } catch (SQLException e) {
      return HttpResponse.serverError(e.getMessage());
    }

    byte[] token = tokenSigner.createSignedToken(username);
    return HttpResponse.ok(token).contentType(MediaType.APPLICATION_OCTET_STREAM);
  }

  private void logOverload() {
    long now = System.nanoTime();
    while (true) {
      long previous = lastOverloadLogNanos.get();
      if (previous != Long.MIN_VALUE && now - previous < OVERLOAD_LOG_INTERVAL_NANOS) {
        return;
      }
      if (lastOverloadLogNanos.compareAndSet(previous, now)) {
        logger.log(Level.WARNING, "Registration rejected at PBKDF2 capacity: {0}", hashLimiter.stats());
        return;
      }
    }
  }

  private static @Nullable String getParam(HttpRequest<?> request, @Nullable Map<String, String> body, String key) {
    if (body != null && body.containsKey(key)) {
      return body.get(key);
    }
    return request.getParameters().get(key);
  }

  private static String getSetting(Connection conn, String property, String defaultValue) throws SQLException {
    try (PreparedStatement stmt = conn.prepareStatement("SELECT value FROM settings WHERE property = ?")) {
      stmt.setString(1, property);
      try (ResultSet rs = stmt.executeQuery()) {
        if (rs.next()) {
          return rs.getString("value");
        }
      }
    }
    return defaultValue;
  }

  private static int getIntSetting(Connection conn, String property, int defaultValue) throws SQLException {
    String val = getSetting(conn, property, String.valueOf(defaultValue));
    try {
      return Integer.parseInt(val);
    } catch (NumberFormatException e) {
      return defaultValue;
    }
  }
}
