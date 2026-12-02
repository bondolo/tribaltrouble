package com.oddlabs.matchservlet;

import com.oddlabs.util.PasswordHashLimiter;
import com.oddlabs.util.PasswordHashLimiterTestSupport;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Replaces;
import jakarta.inject.Singleton;
import java.time.Duration;

/// Supplies a controllable hash limiter to services integration tests.
@Factory
final class PasswordHashLimiterTestFactory {
  @Singleton
  @Replaces(bean = PasswordHashLimiter.class)
  PasswordHashLimiter passwordHashLimiter(PasswordHashLimiterConfig config, PasswordHashGate gate) {
    return PasswordHashLimiterTestSupport.create(
        config.resolvedMaxConcurrent(),
        config.resolvedMaxPending(),
        Duration.ofMillis(config.acquireTimeoutMs()),
        gate::beforeHash);
  }
}
