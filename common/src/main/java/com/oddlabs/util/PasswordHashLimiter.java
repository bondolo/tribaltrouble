package com.oddlabs.util;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/// Bounds concurrent and queued password hashing work.
public final class PasswordHashLimiter {
  public static final int DEFAULT_MAX_CONCURRENT = Math.max(1, Runtime.getRuntime().availableProcessors());
  public static final int DEFAULT_MAX_PENDING = DEFAULT_MAX_CONCURRENT * 4;
  public static final Duration DEFAULT_ACQUIRE_TIMEOUT = Duration.ofSeconds(5);

  /// Snapshot of limiter concurrency and rejection counters.
  public record Stats(
      int activeDerivations,
      int queuedWaiters,
      long rejectedAdmissions,
      long acquireTimeouts,
      long cancelledWaits,
      long completedDerivations) {}

  /// Supplies password-hash operations for the limiter and its package-level tests.
  interface HasherOperations {
    String hash(String password);

    boolean isSupportedHash(String storedHash);

    boolean verify(String password, String storedHash);

    void dummyVerify(String password);
  }

  /// Delegates limited operations to the production password hasher.
  private static final class DefaultHasherOperations implements HasherOperations {
    @Override
    public String hash(String password) {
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
  }

  private final long acquireTimeoutNanos;
  private final Semaphore admissionPermits;
  private final Semaphore computePermits;
  private final HasherOperations hasher;
  private final AtomicInteger activeDerivations = new AtomicInteger();
  private final AtomicInteger queuedWaiters = new AtomicInteger();
  private final LongAdder rejectedAdmissions = new LongAdder();
  private final LongAdder acquireTimeouts = new LongAdder();
  private final LongAdder cancelledWaits = new LongAdder();
  private final LongAdder completedDerivations = new LongAdder();

  public PasswordHashLimiter(int maxConcurrent, int maxPending, Duration acquireTimeout) {
    this(maxConcurrent, maxPending, acquireTimeout, new DefaultHasherOperations());
  }

  PasswordHashLimiter(int maxConcurrent, int maxPending, Duration acquireTimeout, HasherOperations hasher) {
    if (maxConcurrent < 1 || maxPending < 0 || acquireTimeout.isNegative()) {
      throw new IllegalArgumentException("Invalid password hash limiter configuration");
    }
    int totalPermits;
    try {
      totalPermits = Math.addExact(maxConcurrent, maxPending);
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("Total admitted password hashing work exceeds integer range", e);
    }
    long timeoutNanos;
    try {
      timeoutNanos = acquireTimeout.toNanos();
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("Acquire timeout exceeds nanosecond range", e);
    }
    this.acquireTimeoutNanos = timeoutNanos;
    this.admissionPermits = new Semaphore(totalPermits, false);
    this.computePermits = new Semaphore(maxConcurrent, true);
    this.hasher = hasher;
  }

  public static PasswordHashLimiter defaultLimiter() {
    return new PasswordHashLimiter(DEFAULT_MAX_CONCURRENT, DEFAULT_MAX_PENDING, DEFAULT_ACQUIRE_TIMEOUT);
  }

  public String hash(String password) throws PasswordHashOverloadedException {
    return runBounded(() -> hasher.hash(password));
  }

  public boolean verify(String password, String storedHash) throws PasswordHashOverloadedException {
    return runBounded(() -> {
      if (!hasher.isSupportedHash(storedHash)) {
        hasher.dummyVerify(password);
        return false;
      }
      return hasher.verify(password, storedHash);
    });
  }

  public void dummyVerify(String password) throws PasswordHashOverloadedException {
    runBounded(() -> {
      hasher.dummyVerify(password);
      return null;
    });
  }

  public Stats stats() {
    return new Stats(
        activeDerivations.get(),
        queuedWaiters.get(),
        rejectedAdmissions.sum(),
        acquireTimeouts.sum(),
        cancelledWaits.sum(),
        completedDerivations.sum());
  }

  private <T extends @Nullable Object> T runBounded(Supplier<T> work) throws PasswordHashOverloadedException {
    if (!admissionPermits.tryAcquire()) {
      rejectedAdmissions.increment();
      throw new PasswordHashOverloadedException("PBKDF2 queue full");
    }
    try {
      boolean acquired;
      queuedWaiters.incrementAndGet();
      try {
        acquired = computePermits.tryAcquire(acquireTimeoutNanos, TimeUnit.NANOSECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        cancelledWaits.increment();
        throw new PasswordHashOverloadedException("Interrupted waiting for PBKDF2 permit", e);
      } finally {
        queuedWaiters.decrementAndGet();
      }
      if (!acquired) {
        acquireTimeouts.increment();
        throw new PasswordHashOverloadedException("Timed out waiting for PBKDF2 permit");
      }
      activeDerivations.incrementAndGet();
      try {
        T result = work.get();
        completedDerivations.increment();
        return result;
      } finally {
        activeDerivations.decrementAndGet();
        computePermits.release();
      }
    } finally {
      admissionPermits.release();
    }
  }
}
