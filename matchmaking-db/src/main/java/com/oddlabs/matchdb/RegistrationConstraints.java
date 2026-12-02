package com.oddlabs.matchdb;

import java.sql.SQLException;
import java.util.Locale;

/// Identifies registration-specific database constraint violations.
public final class RegistrationConstraints {
  private RegistrationConstraints() {}

  public static boolean isUsernameUniqueViolation(SQLException exception) {
    String message = String.valueOf(exception.getMessage()).toLowerCase(Locale.ROOT);
    boolean usernameConstraint =
        message.contains("registrations.username")
            || message.contains("registrations_username")
            || message.contains("registrations (username)")
            || message.contains("registrations(username)");
    if (!usernameConstraint) {
      return false;
    }
    int errorCode = exception.getErrorCode();
    return "23505".equals(exception.getSQLState())
        || errorCode == 1062
        || errorCode == 1555
        || errorCode == 2067
        || (errorCode == 19 && message.contains("unique constraint failed"));
  }
}
