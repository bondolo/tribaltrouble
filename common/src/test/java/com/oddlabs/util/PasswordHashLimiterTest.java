package com.oddlabs.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Tests bounded admission and cancellation behavior for [PasswordHashLimiter].
@NullMarked
final class PasswordHashLimiterTest {
  @Test
  void constructorRejectsInvalidLimitsAndTimeouts() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> new PasswordHashLimiter(0, 0, Duration.ZERO));
    assertThrows(IllegalArgumentException.class, () -> new PasswordHashLimiter(1, -1, Duration.ZERO));
    assertThrows(IllegalArgumentException.class, () -> new PasswordHashLimiter(1, 0, Duration.ofNanos(-1)));
    assertThrows(IllegalArgumentException.class, () -> new PasswordHashLimiter(Integer.MAX_VALUE, 1, Duration.ZERO));
    assertThrows(IllegalArgumentException.class, () -> new PasswordHashLimiter(1, 0, Duration.ofDays(200_000)));

    PasswordHashLimiter limiter = new PasswordHashLimiter(1, 0, Duration.ofNanos(1), operations(() -> {}));
    assertEquals("password", limiter.hash("password"));
  }

  @Test
  void verifiesSupportedHashesAndRunsDummyWorkForUnsupportedHashes() throws Exception {
    PasswordHashLimiter limiter = new PasswordHashLimiter(1, 0, Duration.ZERO);
    String lowerCostHash = PasswordHasher.hash("password", 1_000);
    String higherCostHash = PasswordHasher.hash("password", 2_000);

    assertTrue(limiter.verify("password", lowerCostHash));
    assertTrue(limiter.verify("password", higherCostHash));
    assertFalse(limiter.verify("wrong", lowerCostHash));

    AtomicInteger dummyVerifications = new AtomicInteger();
    PasswordHashLimiter normalizingLimiter =
        new PasswordHashLimiter(
            1,
            0,
            Duration.ZERO,
            new PasswordHashLimiter.HasherOperations() {
              @Override
              public String hash(String password) {
                return password;
              }

              @Override
              public boolean isSupportedHash(String storedHash) {
                return "supported".equals(storedHash);
              }

              @Override
              public boolean verify(String password, String storedHash) {
                return true;
              }

              @Override
              public void dummyVerify(String password) {
                dummyVerifications.incrementAndGet();
              }
            });

    assertFalse(normalizingLimiter.verify("password", "malformed"));
    assertEquals(1, dummyVerifications.get());
  }

  @Test
  void admissionBoundsActiveAndPendingWorkAndRecoversAfterRelease() throws Exception {
    CountDownLatch entered = new CountDownLatch(2);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger active = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    PasswordHashLimiter limiter =
        new PasswordHashLimiter(
            2,
            1,
            Duration.ofSeconds(5),
            operations(() -> {
              int current = active.incrementAndGet();
              peak.accumulateAndGet(current, Math::max);
              entered.countDown();
              awaitUninterruptibly(release);
              active.decrementAndGet();
            }));

    AtomicReference<@Nullable Throwable> firstFailure = new AtomicReference<>();
    AtomicReference<@Nullable Throwable> secondFailure = new AtomicReference<>();
    AtomicReference<@Nullable Throwable> thirdFailure = new AtomicReference<>();
    Thread first = startHash(limiter, firstFailure);
    Thread second = startHash(limiter, secondFailure);
    assertTrue(entered.await(5, TimeUnit.SECONDS));
    Thread third = startHash(limiter, thirdFailure);
    awaitCondition(() -> limiter.stats().queuedWaiters() >= 1);

    assertThrows(PasswordHashOverloadedException.class, () -> limiter.hash("overflow"));
    assertEquals(1, limiter.stats().rejectedAdmissions());
    assertEquals(2, limiter.stats().activeDerivations());

    release.countDown();
    first.join(5_000);
    second.join(5_000);
    third.join(5_000);
    assertFalse(first.isAlive());
    assertFalse(second.isAlive());
    assertFalse(third.isAlive());
    assertNull(firstFailure.get());
    assertNull(secondFailure.get());
    assertNull(thirdFailure.get());
    assertEquals(2, peak.get());

    assertEquals("recovered", limiter.hash("recovered"));
  }

  @Test
  void timedOutWaiterReleasesAdmissionAndComputeCapacity() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    PasswordHashLimiter limiter =
        new PasswordHashLimiter(
            1,
            1,
            Duration.ofMillis(20),
            operations(() -> {
              entered.countDown();
              awaitUninterruptibly(release);
            }));
    Thread worker = startHash(limiter, new AtomicReference<>());
    assertTrue(entered.await(5, TimeUnit.SECONDS));

    assertThrows(PasswordHashOverloadedException.class, () -> limiter.hash("timeout"));
    assertEquals(1, limiter.stats().acquireTimeouts());

    release.countDown();
    worker.join(5_000);
    assertFalse(worker.isAlive());
    assertEquals("available", limiter.hash("available"));
  }

  @Test
  void interruptingQueuedWaiterRestoresInterruptAndReleasesAdmission() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    PasswordHashLimiter limiter =
        new PasswordHashLimiter(
            1,
            1,
            Duration.ofSeconds(5),
            operations(() -> {
              entered.countDown();
              awaitUninterruptibly(release);
            }));
    Thread holder = startHash(limiter, new AtomicReference<>());
    assertTrue(entered.await(5, TimeUnit.SECONDS));
    AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
    AtomicReference<@Nullable Boolean> interrupted = new AtomicReference<>(false);
    Thread waiter =
        Thread.startVirtualThread(() -> {
          try {
            limiter.hash("waiter");
          } catch (PasswordHashOverloadedException e) {
            failure.set(e);
            interrupted.set(Thread.currentThread().isInterrupted());
          }
        });
    awaitCondition(() -> limiter.stats().queuedWaiters() >= 1);
    waiter.interrupt();
    waiter.join(5_000);

    assertFalse(waiter.isAlive());
    assertInstanceOf(PasswordHashOverloadedException.class, failure.get());
    assertTrue(interrupted.get());
    assertEquals(1, limiter.stats().cancelledWaits());

    release.countDown();
    holder.join(5_000);
    assertFalse(holder.isAlive());
    assertEquals("available", limiter.hash("available"));
  }

  @Test
  void interruptingRunningWorkDoesNotReleaseItsPermitEarly() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    PasswordHashLimiter limiter =
        new PasswordHashLimiter(
            1,
            0,
            Duration.ZERO,
            operations(() -> {
              entered.countDown();
              awaitUninterruptibly(release);
            }));
    Thread worker = startHash(limiter, new AtomicReference<>());
    assertTrue(entered.await(5, TimeUnit.SECONDS));
    worker.interrupt();

    assertThrows(PasswordHashOverloadedException.class, () -> limiter.hash("still-running"));
    assertEquals(1, limiter.stats().activeDerivations());

    release.countDown();
    worker.join(5_000);
    assertFalse(worker.isAlive());
    assertEquals(0, limiter.stats().activeDerivations());
    assertEquals("available", limiter.hash("available"));
  }

  private static PasswordHashLimiter.HasherOperations operations(Runnable work) {
    return new PasswordHashLimiter.HasherOperations() {
      @Override
      public String hash(String password) {
        work.run();
        return password;
      }

      @Override
      public boolean isSupportedHash(@Nullable String storedHash) {
        return true;
      }

      @Override
      public boolean verify(String password, @Nullable String storedHash) {
        work.run();
        return true;
      }

      @Override
      public void dummyVerify(String password) {
        work.run();
      }
    };
  }

  private static Thread startHash(PasswordHashLimiter limiter, AtomicReference<@Nullable Throwable> failure) {
    return Thread.startVirtualThread(() -> {
      try {
        limiter.hash("password");
      } catch (PasswordHashOverloadedException e) {
        failure.set(e);
      }
    });
  }

  private static void awaitUninterruptibly(CountDownLatch latch) {
    boolean interrupted = false;
    while (true) {
      try {
        latch.await();
        break;
      } catch (InterruptedException _) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private static void awaitCondition(BooleanSupplier condition) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() >= deadline) {
        throw new AssertionError("Condition was not satisfied before timeout");
      }
      Thread.onSpinWait();
    }
  }
}
