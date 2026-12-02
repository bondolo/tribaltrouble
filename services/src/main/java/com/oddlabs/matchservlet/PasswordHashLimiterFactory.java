package com.oddlabs.matchservlet;

import com.oddlabs.util.PasswordHashLimiter;
import io.micronaut.context.annotation.Factory;
import jakarta.inject.Singleton;
import java.time.Duration;

/// Creates the shared password-hash limiter from Micronaut configuration.
@Factory
final class PasswordHashLimiterFactory {
  @Singleton
  PasswordHashLimiter passwordHashLimiter(PasswordHashLimiterConfig config) {
    return new PasswordHashLimiter(
        config.resolvedMaxConcurrent(), config.resolvedMaxPending(), Duration.ofMillis(config.acquireTimeoutMs()));
  }
}
