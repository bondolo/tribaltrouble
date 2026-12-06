package com.oddlabs.net;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Coordinates event-loop action dispatch, virtual-thread task completion, and heartbeat/timeout scheduling. Pass a
/// [TlsConfig] for encrypted connections; constructors without one are for loopback harnesses and tests. Selector ticks
/// are serialized with each other and with shutdown.
public final class NetworkSelector implements AutoCloseable {
  private static final Logger logger = Logger.getLogger(NetworkSelector.class.getName());

  static final long HEARTBEAT_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(4);
  static final long HEARTBEAT_INTERVAL_MILLIS = HEARTBEAT_TIMEOUT_MILLIS / 2;
  static final long TLS_HANDSHAKE_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(15);
  static final long CLOSE_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(2);

  private final TimeManager time_manager;
  private final Map<FramedConnection<?, ?>, Deadline> heartbeatSendDeadlines = new HashMap<>();
  private final NavigableSet<Deadline> heartbeatSendQueue =
      new TreeSet<>(Comparator.comparingLong(Deadline::deadline).thenComparingLong(Deadline::sequence));
  private final Map<FramedConnection<?, ?>, Deadline> heartbeatTimeoutDeadlines = new HashMap<>();
  private final NavigableSet<Deadline> heartbeatTimeoutQueue =
      new TreeSet<>(Comparator.comparingLong(Deadline::deadline).thenComparingLong(Deadline::sequence));
  private final Queue<Runnable> pendingActions = new ConcurrentLinkedQueue<>();
  private final Set<AutoCloseable> managedResources = ConcurrentHashMap.newKeySet();
  private final Object actionLock = new Object();
  private final Object selectorLock = new Object();
  private final @Nullable TlsConfig tlsConfig;

  private volatile @Nullable Thread selectorThread;
  private volatile @Nullable TaskThread task_thread;
  private boolean wakeupPending;
  private long nextDeadlineSequence;
  private volatile boolean closed;

  public NetworkSelector() throws IOException {
    this(TimeManager.DEFAULT, null);
  }

  public NetworkSelector(TimeManager time_manager) throws IOException {
    this(time_manager, null);
  }

  public NetworkSelector(@Nullable TlsConfig tlsConfig) throws IOException {
    this(TimeManager.DEFAULT, tlsConfig);
  }

  public NetworkSelector(TimeManager time_manager, @Nullable TlsConfig tlsConfig) throws IOException {
    this.time_manager = time_manager;
    this.tlsConfig = tlsConfig;
  }

  @Nullable TlsConfig getTlsConfig() {
    return tlsConfig;
  }

  public TaskThread getTaskThread() {
    synchronized (actionLock) {
      if (closed) {
        throw new IllegalStateException("Network selector is closed");
      }
      TaskThread current = task_thread;
      if (current == null) {
        current = new TaskThread(this::wakeup);
        task_thread = current;
      }
      return current;
    }
  }

  void registerResource(AutoCloseable resource) {
    if (closed) {
      closeQuietly(resource);
      return;
    }
    managedResources.add(resource);
    if (closed && managedResources.remove(resource)) {
      closeQuietly(resource);
    }
  }

  void unregisterResource(AutoCloseable resource) {
    managedResources.remove(resource);
  }

  private void wakeup() {
    synchronized (actionLock) {
      wakeupPending = true;
      actionLock.notifyAll();
    }
  }

  boolean execute(Runnable action) {
    if (Thread.currentThread() == selectorThread) {
      if (closed) {
        return false;
      }
      action.run();
      return true;
    }
    synchronized (actionLock) {
      if (closed) {
        return false;
      }
      pendingActions.add(action);
      wakeupPending = true;
      actionLock.notifyAll();
      return true;
    }
  }

  void registerForHeartbeat(FramedConnection<?, ?> conn) {
    long now = time_manager.getMillis();
    scheduleDeadline(heartbeatSendDeadlines, heartbeatSendQueue, conn, now + HEARTBEAT_INTERVAL_MILLIS);
    scheduleDeadline(heartbeatTimeoutDeadlines, heartbeatTimeoutQueue, conn, now + HEARTBEAT_TIMEOUT_MILLIS);
  }

  void registerForTlsHandshake(FramedConnection<?, ?> conn) {
    scheduleDeadline(
        heartbeatTimeoutDeadlines,
        heartbeatTimeoutQueue,
        conn,
        time_manager.getMillis() + TLS_HANDSHAKE_TIMEOUT_MILLIS);
  }

  void registerForCloseTimeout(FramedConnection<?, ?> conn) {
    Deadline sendDeadline = heartbeatSendDeadlines.remove(conn);
    if (sendDeadline != null) {
      heartbeatSendQueue.remove(sendDeadline);
    }
    scheduleDeadline(
        heartbeatTimeoutDeadlines, heartbeatTimeoutQueue, conn, time_manager.getMillis() + CLOSE_TIMEOUT_MILLIS);
  }

  void resetHeartbeatTimeout(FramedConnection<?, ?> conn) {
    if (heartbeatTimeoutDeadlines.containsKey(conn)) {
      scheduleDeadline(
          heartbeatTimeoutDeadlines, heartbeatTimeoutQueue, conn, time_manager.getMillis() + HEARTBEAT_TIMEOUT_MILLIS);
    }
  }

  void unregisterForHeartbeat(FramedConnection<?, ?> conn) {
    Deadline sendDeadline = heartbeatSendDeadlines.remove(conn);
    if (sendDeadline != null) {
      heartbeatSendQueue.remove(sendDeadline);
    }
    Deadline timeoutDeadline = heartbeatTimeoutDeadlines.remove(conn);
    if (timeoutDeadline != null) {
      heartbeatTimeoutQueue.remove(timeoutDeadline);
    }
  }

  private void scheduleDeadline(
      Map<FramedConnection<?, ?>, Deadline> deadlines,
      NavigableSet<Deadline> queue,
      FramedConnection<?, ?> connection,
      long deadline) {
    Deadline scheduled = new Deadline(connection, deadline, nextDeadlineSequence++);
    Deadline previous = deadlines.put(connection, scheduled);
    if (previous != null) {
      queue.remove(previous);
    }
    queue.add(scheduled);
  }

  private void processTasks() {
    TaskThread currentTaskThread = task_thread;
    if (currentTaskThread != null) {
      currentTaskThread.poll();
    }
  }

  private void processPendingActions() {
    Runnable action;
    while ((action = pendingActions.poll()) != null) {
      if (closed) {
        return;
      }
      action.run();
    }
  }

  private long processHeartbeats(long now) {
    while (true) {
      Deadline firstTimeout = heartbeatTimeoutQueue.isEmpty() ? null : heartbeatTimeoutQueue.first();
      if (firstTimeout == null || firstTimeout.deadline() > now) {
        break;
      }
      heartbeatTimeoutQueue.remove(firstTimeout);
      heartbeatTimeoutDeadlines.remove(firstTimeout.connection());
      firstTimeout.connection().timeout();
    }
    while (true) {
      Deadline firstSend = heartbeatSendQueue.isEmpty() ? null : heartbeatSendQueue.first();
      if (firstSend == null || firstSend.deadline() > now) {
        break;
      }
      heartbeatSendQueue.remove(firstSend);
      FramedConnection<?, ?> conn = firstSend.connection();
      heartbeatSendDeadlines.remove(conn);
      conn.sendHeartbeat();
      if (conn.isConnected()) {
        scheduleDeadline(heartbeatSendDeadlines, heartbeatSendQueue, conn, now + HEARTBEAT_INTERVAL_MILLIS);
      }
    }
    long nextDeadline = Long.MAX_VALUE;
    Deadline nextTimeout = heartbeatTimeoutQueue.isEmpty() ? null : heartbeatTimeoutQueue.first();
    if (nextTimeout != null) {
      nextDeadline = Math.min(nextDeadline, nextTimeout.deadline());
    }
    Deadline nextSend = heartbeatSendQueue.isEmpty() ? null : heartbeatSendQueue.first();
    if (nextSend != null) {
      nextDeadline = Math.min(nextDeadline, nextSend.deadline());
    }
    return nextDeadline == Long.MAX_VALUE ? 0L : Math.max(1L, nextDeadline - now);
  }

  public void tickBlocking(long timeout) throws IOException {
    synchronized (selectorLock) {
      if (closed) {
        return;
      }
      Thread previousSelectorThread = selectorThread;
      selectorThread = Thread.currentThread();
      try {
        synchronized (actionLock) {
          wakeupPending = false;
        }
        processTasks();
        processPendingActions();
        long nextHeartbeat = processHeartbeats(time_manager.getMillis());
        long waitTimeout;
        if (nextHeartbeat == 0L) {
          waitTimeout = Math.max(0L, timeout);
        } else if (timeout <= 0L) {
          waitTimeout = nextHeartbeat;
        } else {
          waitTimeout = Math.min(nextHeartbeat, timeout);
        }
        synchronized (actionLock) {
          long deadlineNanos = waitTimeout > 0L ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitTimeout) : 0L;
          while (!closed && !wakeupPending && pendingActions.isEmpty()) {
            try {
              if (waitTimeout > 0L) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                  break;
                }
                actionLock.wait(Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
              } else {
                actionLock.wait();
              }
            } catch (InterruptedException _) {
              Thread.currentThread().interrupt();
              break;
            }
          }
          wakeupPending = false;
        }
        if (!closed) {
          processTasks();
          processPendingActions();
          processHeartbeats(time_manager.getMillis());
        }
      } finally {
        selectorThread = previousSelectorThread;
      }
    }
  }

  public void tickBlocking() throws IOException {
    tickBlocking(0);
  }

  public void tick() throws IOException {
    synchronized (selectorLock) {
      if (closed) {
        return;
      }
      Thread previousSelectorThread = selectorThread;
      selectorThread = Thread.currentThread();
      try {
        processTasks();
        processPendingActions();
        processHeartbeats(time_manager.getMillis());
      } finally {
        selectorThread = previousSelectorThread;
      }
    }
  }

  public TimeManager getTimeManager() {
    return time_manager;
  }

  @Override
  public void close() {
    synchronized (actionLock) {
      closed = true;
      pendingActions.clear();
      wakeupPending = true;
      actionLock.notifyAll();
    }
    synchronized (selectorLock) {
      TaskThread currentTaskThread = task_thread;
      if (currentTaskThread != null) {
        currentTaskThread.close();
        task_thread = null;
      }
      for (AutoCloseable resource : List.copyOf(managedResources)) {
        if (resource instanceof FramedConnection<?, ?> connection) {
          connection.forceClose();
        } else {
          closeQuietly(resource);
        }
      }
      managedResources.clear();
      heartbeatSendDeadlines.clear();
      heartbeatSendQueue.clear();
      heartbeatTimeoutDeadlines.clear();
      heartbeatTimeoutQueue.clear();
    }
  }

  private static void closeQuietly(AutoCloseable resource) {
    try {
      resource.close();
    } catch (Exception e) {
      logger.log(Level.FINE, "Error closing managed network resource", e);
    }
  }

  /// A scheduled deadline for one connection.
  private record Deadline(FramedConnection<?, ?> connection, long deadline, long sequence) {}
}
