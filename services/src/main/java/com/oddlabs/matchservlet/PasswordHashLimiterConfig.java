package com.oddlabs.matchservlet;

import com.oddlabs.util.PasswordHashLimiter;
import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;
import org.jspecify.annotations.Nullable;

/// Configures bounded password hashing admission for HTTP registration.
@ConfigurationProperties("tribaltrouble.auth.pbkdf2")
record PasswordHashLimiterConfig(
    @Nullable Integer maxConcurrent,
    @Nullable Integer maxPending,
    @Bindable(defaultValue = "5000") long acquireTimeoutMs) {
  int resolvedMaxConcurrent() {
    return maxConcurrent != null ? maxConcurrent : PasswordHashLimiter.DEFAULT_MAX_CONCURRENT;
  }

  int resolvedMaxPending() {
    return maxPending != null ? maxPending : PasswordHashLimiter.DEFAULT_MAX_PENDING;
  }
}
