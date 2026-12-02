package com.oddlabs.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link TaskThread}.
@NullMarked
class TaskThreadTest {

  @Test
  void testSuccessfulTaskExecution() throws InterruptedException {
    CountDownLatch notified = new CountDownLatch(1);
    AtomicReference<@Nullable String> completedResult = new AtomicReference<>();
    AtomicReference<@Nullable Throwable> failedError = new AtomicReference<>();

    try (TaskThread taskThread = new TaskThread(new NotDeterministic(), notified::countDown)) {
      taskThread.addTask(
          () -> "hello from virtual thread",
          new TaskCallback<>() {
            @Override
            public void taskCompleted(String result) {
              completedResult.set(result);
            }

            @Override
            public void taskFailed(Throwable e) {
              failedError.set(e);
            }
          });

      assertTrue(notified.await(5, TimeUnit.SECONDS), "Notification action should be invoked");
      taskThread.poll();

      assertEquals("hello from virtual thread", completedResult.get());
      assertNull(failedError.get());
    }
  }

  @Test
  void testFailedTaskExecution() throws InterruptedException {
    CountDownLatch notified = new CountDownLatch(1);
    AtomicReference<@Nullable String> completedResult = new AtomicReference<>();
    AtomicReference<@Nullable Throwable> failedError = new AtomicReference<>();

    try (TaskThread taskThread = new TaskThread(new NotDeterministic(), notified::countDown)) {
      taskThread.addTask(
          () -> {
            throw new IOException("Simulated network failure");
          },
          new TaskCallback<String>() {
            @Override
            public void taskCompleted(String result) {
              completedResult.set(result);
            }

            @Override
            public void taskFailed(Throwable e) {
              failedError.set(e);
            }
          });

      assertTrue(notified.await(5, TimeUnit.SECONDS), "Notification action should be invoked on failure");
      taskThread.poll();

      assertNull(completedResult.get());
      assertInstanceOf(IOException.class, failedError.get());
      assertEquals("Simulated network failure", failedError.get().getMessage());
    }
  }

  @Test
  void testCancelledTaskDoesNotDeliver() throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch block = new CountDownLatch(1);
    CountDownLatch notified = new CountDownLatch(1);
    AtomicBoolean delivered = new AtomicBoolean(false);

    try (TaskThread taskThread = new TaskThread(new NotDeterministic(), notified::countDown)) {
      Task task =
          taskThread.addTask(
              () -> {
                started.countDown();
                block.await(2, TimeUnit.SECONDS);
                return "cancelled-data";
              },
              new TaskCallback<>() {
                @Override
                public void taskCompleted(String result) {
                  delivered.set(true);
                }

                @Override
                public void taskFailed(Throwable e) {
                  delivered.set(true);
                }
              });

      assertTrue(started.await(5, TimeUnit.SECONDS), "Task should start execution");
      task.cancel();
      block.countDown();

      assertTrue(notified.await(5, TimeUnit.SECONDS), "Notification action should be invoked after task finishes");
      taskThread.poll();

      assertFalse(delivered.get(), "Cancelled task should not deliver results to callback");
    }
  }

  @Test
  void testCancelBeforeStartRemovesCallback() {
    QueuedExecutorService executor = new QueuedExecutorService();
    AtomicBoolean delivered = new AtomicBoolean(false);

    try (TaskThread taskThread = new TaskThread(new NotDeterministic(), null, executor)) {
      Task task =
          taskThread.addTask(
              () -> "never runs",
              new TaskCallback<>() {
                @Override
                public void taskCompleted(String result) {
                  delivered.set(true);
                }

                @Override
                public void taskFailed(Throwable e) {
                  delivered.set(true);
                }
              });

      assertEquals(1, taskThread.pendingCallbackCount());
      task.cancel();

      assertEquals(0, taskThread.pendingCallbackCount());
      executor.runNext();
      taskThread.poll();
      assertFalse(delivered.get());
    }
  }

  @Test
  void testDeserializedBlockingTaskCanBeCancelled() throws Exception {
    TaskThread.BlockingTask task = new TaskThread.BlockingTask(0, () -> {});
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(task);
    }
    TaskThread.BlockingTask deserialized;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      deserialized = (TaskThread.BlockingTask) input.readObject();
    }

    deserialized.cancel();

    assertTrue(deserialized.cancelled);
  }

  @Test
  void testAddingTaskAfterCloseDoesNotRetainCallback() {
    AtomicBoolean delivered = new AtomicBoolean(false);
    TaskThread taskThread = new TaskThread(new NotDeterministic(), null, null);
    taskThread.close();

    Task task =
        taskThread.addTask(
            () -> "never runs",
            new TaskCallback<>() {
              @Override
              public void taskCompleted(String result) {
                delivered.set(true);
              }

              @Override
              public void taskFailed(Throwable e) {
                delivered.set(true);
              }
            });

    assertTrue(((TaskThread.BlockingTask) task).cancelled);
    assertEquals(0, taskThread.pendingCallbackCount());
    taskThread.poll();
    assertFalse(delivered.get());
  }

  /// Holds submitted tasks until a test explicitly starts them.
  private static final class QueuedExecutorService extends AbstractExecutorService {
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private boolean shutdown;

    @Override
    public void shutdown() {
      shutdown = true;
    }

    @Override
    public List<Runnable> shutdownNow() {
      shutdown = true;
      List<Runnable> pendingTasks = List.copyOf(tasks);
      tasks.clear();
      return pendingTasks;
    }

    @Override
    public boolean isShutdown() {
      return shutdown;
    }

    @Override
    public boolean isTerminated() {
      return shutdown && tasks.isEmpty();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
      return isTerminated();
    }

    @Override
    public void execute(Runnable command) {
      if (shutdown) {
        throw new IllegalStateException("Executor is shut down");
      }
      tasks.add(command);
    }

    void runNext() {
      Runnable task = tasks.remove();
      task.run();
    }
  }
}
