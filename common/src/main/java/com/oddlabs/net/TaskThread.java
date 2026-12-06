package com.oddlabs.net;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/// Executes asynchronous tasks on virtual threads and dispatches completed results back to the caller's thread.
public final class TaskThread implements AutoCloseable {
  private final Map<Integer, TaskCallback<?>> id_to_callback = new ConcurrentHashMap<>();
  private final Queue<BlockingTask> finished_tasks = new ConcurrentLinkedQueue<>();
  private final AtomicInteger current_id = new AtomicInteger();
  private final Object lifecycleLock = new Object();
  private final @Nullable Runnable notification_action;
  private final ExecutorService executor;
  private boolean finished;

  public TaskThread(@Nullable Runnable notification_action) {
    this(notification_action, Executors.newVirtualThreadPerTaskExecutor());
  }

  TaskThread(@Nullable Runnable notification_action, ExecutorService executor) {
    this.notification_action = notification_action;
    this.executor = executor;
  }

  static final class BlockingTask implements Task {
    final int id;
    volatile boolean cancelled;
    @Nullable TaskResult<?> result;
    private @Nullable Future<?> future;
    private final Runnable cancelCleanup;

    BlockingTask(int id, Runnable cancelCleanup) {
      this.id = id;
      this.cancelCleanup = cancelCleanup;
    }

    void setFuture(Future<?> future) {
      this.future = future;
    }

    @Override
    public void cancel() {
      cancelled = true;
      cancelCleanup.run();
      Future<?> f = future;
      if (f != null) {
        f.cancel(true);
      }
    }
  }

  sealed interface TaskResult<T> permits TaskFailed, TaskSucceeded {
    void deliverResult(TaskCallback<T> callback);
  }

  record TaskFailed<T>(Throwable result) implements TaskResult<T> {
    @Override
    public void deliverResult(TaskCallback<T> callback) {
      callback.taskFailed(result);
    }
  }

  record TaskSucceeded<T>(@Nullable T result) implements TaskResult<T> {
    @Override
    public void deliverResult(TaskCallback<T> callback) {
      callback.taskCompleted(result);
    }
  }

  public <T> Task addTask(Callable<T> callable, TaskCallback<T> callback) {
    int task_id = current_id.getAndIncrement();
    BlockingTask task = new BlockingTask(task_id, () -> id_to_callback.remove(task_id));
    synchronized (lifecycleLock) {
      if (finished) {
        task.cancel();
        return task;
      }
      id_to_callback.put(task_id, callback);
      Future<?> future = executor.submit(() -> runTask(task, callable));
      task.setFuture(future);
    }
    return task;
  }

  int pendingCallbackCount() {
    return id_to_callback.size();
  }

  private void runTask(BlockingTask task, Callable<?> callable) {
    TaskResult<?> result;
    try {
      Object callable_result = callable.call();
      result = new TaskSucceeded<>(callable_result);
    } catch (Throwable t) {
      result = new TaskFailed<>(t);
    }
    synchronized (lifecycleLock) {
      if (finished) {
        return;
      }
      task.result = result;
      finished_tasks.add(task);
    }
    if (notification_action != null) {
      notification_action.run();
    }
  }

  public void poll() {
    while (true) {
      BlockingTask task = finished_tasks.poll();
      if (task == null) {
        return;
      }
      TaskCallback<?> callback = id_to_callback.remove(task.id);
      if (!task.cancelled && callback != null && task.result != null) {
        deliver(task.result, callback);
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static <T> void deliver(TaskResult<?> result, TaskCallback<?> callback) {
    ((TaskResult<T>) result).deliverResult((TaskCallback<T>) callback);
  }

  @Override
  public void close() {
    synchronized (lifecycleLock) {
      finished = true;
    }
    executor.shutdown();
    // briefly wait for clean shutdown
    try {
      //noinspection ResultOfMethodCallIgnored
      executor.awaitTermination(10, TimeUnit.MILLISECONDS);
    } catch (InterruptedException _) {
      Thread.currentThread().interrupt();
    }
    if (!executor.isTerminated()) {
      // force shutdown on any remaining tasks
      executor.shutdownNow();
    }
    id_to_callback.clear();
    finished_tasks.clear();
    if (notification_action != null) {
      notification_action.run();
    }
  }
}
