package com.oddlabs.matchservlet;

import jakarta.inject.Singleton;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/// Holds one password hash operation until a test releases it.
@Singleton
final class PasswordHashGate {
  private final AtomicReference<Gate> nextGate = new AtomicReference<>();

  Gate blockNextHash() {
    Gate gate = new Gate();
    if (!nextGate.compareAndSet(null, gate)) {
      throw new IllegalStateException("A password hash is already gated");
    }
    return gate;
  }

  void beforeHash() {
    Gate gate = nextGate.getAndSet(null);
    if (gate != null) {
      gate.block();
    }
  }

  /// Synchronization points for one gated hash operation.
  static final class Gate {
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);

    boolean awaitStarted() throws InterruptedException {
      return started.await(5, TimeUnit.SECONDS);
    }

    void release() {
      released.countDown();
    }

    private void block() {
      started.countDown();
      try {
        released.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Gated test hash was interrupted", e);
      }
    }
  }
}
