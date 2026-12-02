package com.oddlabs.util;

import java.io.Serial;

/// Signals that password hashing work could not be admitted or started in time.
public final class PasswordHashOverloadedException extends Exception {
  @Serial private static final long serialVersionUID = 1L;

  PasswordHashOverloadedException(String message) {
    super(message);
  }

  PasswordHashOverloadedException(String message, Throwable cause) {
    super(message, cause);
  }
}
