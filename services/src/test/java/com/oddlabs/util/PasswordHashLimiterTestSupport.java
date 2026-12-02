package com.oddlabs.util;

import java.time.Duration;
import org.jspecify.annotations.NullMarked;

/// Builds a password hash limiter with a test-controlled hook before hashing.
@NullMarked
public final class PasswordHashLimiterTestSupport {
  public static PasswordHashLimiter create(int maxConcurrent, int maxPending, Duration timeout, Runnable beforeHash) {
    return new PasswordHashLimiter(
        maxConcurrent,
        maxPending,
        timeout,
        new PasswordHashLimiter.HasherOperations() {
          @Override
          public String hash(String password) {
            beforeHash.run();
            return PasswordHasher.hash(password);
          }

          @Override
          public boolean isSupportedHash(String storedHash) {
            return PasswordHasher.isSupportedHash(storedHash);
          }

          @Override
          public boolean verify(String password, String storedHash) {
            return PasswordHasher.verify(password, storedHash);
          }

          @Override
          public void dummyVerify(String password) {
            PasswordHasher.dummyVerify(password);
          }
        });
  }

  private PasswordHashLimiterTestSupport() {}
}
