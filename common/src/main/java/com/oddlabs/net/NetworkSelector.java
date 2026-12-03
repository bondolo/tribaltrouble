package com.oddlabs.net;

import com.oddlabs.event.Deterministic;
import java.io.IOException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Queue;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/// Manages non-blocking network I/O multiplexing, heartbeat/timeout scheduling, and deterministic handler dispatch.
/// Pass a [TlsConfig] for encrypted connections; constructors without one are for loopback harnesses and tests.
/// Selector ticks are serialized with each other and with shutdown.
public final class NetworkSelector implements AutoCloseable {
  static final long HEARTBEAT_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(4);
  static final long HEARTBEAT_INTERVAL_MILLIS = HEARTBEAT_TIMEOUT_MILLIS / 2;
  static final long TLS_HANDSHAKE_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(15);
  static final long TLS_SHUTDOWN_TIMEOUT_MILLIS = TLS_HANDSHAKE_TIMEOUT_MILLIS;

  private final TimeManager time_manager;
  private int current_handler_id;
  private final Map<Integer, Handler> handler_map = new HashMap<>();
  private final Map<FramedConnection<?, ?>, Deadline> heartbeatSendDeadlines = new HashMap<>();
  private final NavigableSet<Deadline> heartbeatSendQueue =
      new TreeSet<>(Comparator.comparingLong(Deadline::deadline).thenComparingLong(Deadline::sequence));
  private final Map<FramedConnection<?, ?>, Deadline> heartbeatTimeoutDeadlines = new HashMap<>();
  private final NavigableSet<Deadline> heartbeatTimeoutQueue =
      new TreeSet<>(Comparator.comparingLong(Deadline::deadline).thenComparingLong(Deadline::sequence));
  private final Queue<Runnable> pendingActions = new ConcurrentLinkedQueue<>();
  private final Object actionLock = new Object();
  private final Object selectorLock = new Object();
  private volatile @Nullable Thread selectorThread;
  private volatile @Nullable TaskThread task_thread;
  private final Selector selector = Selector.open();

  private final Deterministic deterministic;
  private final @Nullable TlsConfig tlsConfig;
  private long nextDeadlineSequence;
  private volatile boolean closed;

  public NetworkSelector(final Deterministic deterministic) throws IOException {
    this(deterministic, TimeManager.DEFAULT, null);
  }

  public NetworkSelector(Deterministic deterministic, TimeManager time_manager) throws IOException {
    this(deterministic, time_manager, null);
  }

  public NetworkSelector(Deterministic deterministic, @Nullable TlsConfig tlsConfig) throws IOException {
    this(deterministic, TimeManager.DEFAULT, tlsConfig);
  }

  public NetworkSelector(Deterministic deterministic, TimeManager time_manager, @Nullable TlsConfig tlsConfig)
      throws IOException {
    this.deterministic = deterministic;
    this.time_manager = time_manager;
    this.tlsConfig = tlsConfig;
  }

  public Deterministic getDeterministic() {
    return deterministic;
  }

  @Nullable TlsConfig getTlsConfig() {
    return tlsConfig;
  }

  void asyncConnect(String dns_name, int port, Connectable conn) {
    DNSTask task = new DNSTask(dns_name, port, conn);
    getTaskThread().addTask(task, task);
  }

  public TaskThread getTaskThread() {
    synchronized (actionLock) {
      if (closed) {
        throw new IllegalStateException("Network selector is closed");
      }
      TaskThread current = task_thread;
      if (current == null) {
        current = new TaskThread(deterministic, selector::wakeup);
        task_thread = current;
      }
      return current;
    }
  }

  Selector getSelector() {
    return selector;
  }

  void execute(Runnable action) {
    if (Thread.currentThread() == selectorThread) {
      if (!closed) {
        action.run();
      }
      return;
    }
    synchronized (actionLock) {
      if (closed) {
        return;
      }
      pendingActions.add(action);
      selector.wakeup();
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

  void registerForTlsShutdown(FramedConnection<?, ?> conn) {
    scheduleDeadline(
        heartbeatTimeoutDeadlines, heartbeatTimeoutQueue, conn, time_manager.getMillis() + TLS_SHUTDOWN_TIMEOUT_MILLIS);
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
    if (task_thread != null) task_thread.poll();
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
        processTasks();
        processPendingActions();
        long nextHeartbeat = processHeartbeats(time_manager.getMillis());
        long selectTimeout;
        if (nextHeartbeat == 0L) {
          selectTimeout = timeout;
        } else if (timeout == 0L) {
          selectTimeout = nextHeartbeat;
        } else {
          selectTimeout = Math.min(nextHeartbeat, timeout);
        }
        boolean selected = deterministic.log(selector.select(selectTimeout) > 0);
        processPendingActions();
        if (selected && !closed) doTick();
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
        boolean selected = deterministic.log(selector.selectNow() > 0);
        processPendingActions();
        if (selected && !closed) doTick();
      } finally {
        selectorThread = previousSelectorThread;
      }
    }
  }

  public TimeManager getTimeManager() {
    return time_manager;
  }

  void cancelKey(@Nullable SelectionKey key) {
    Integer handler_key = null;
    if (!deterministic.isPlayback() && key != null) {
      handler_key = (Integer) key.attachment();
      key.attach(null);
      key.cancel();
    }
    handler_key = deterministic.log(handler_key);
    if (handler_key != null) {
      handler_map.remove(handler_key);
    }
  }

  void attachToKey(@Nullable SelectionKey key, Handler handler) {
    Integer handler_key = null;
    if (!deterministic.isPlayback() && key != null) {
      handler_key = current_handler_id++;
      key.attach(handler_key);
    }
    handler_key = deterministic.log(handler_key);
    if (handler_key != null) {
      handler_map.put(handler_key, handler);
    }
  }

  private void doTick() throws IOException {
    Iterator<SelectionKey> selected_keys = null;
    if (!deterministic.isPlayback()) selected_keys = selector.selectedKeys().iterator();
    while (deterministic.log(deterministic.isPlayback() || selected_keys.hasNext())) {
      SelectionKey key;
      if (!deterministic.isPlayback()) {
        key = selected_keys.next();
        selected_keys.remove();
      } else key = null;
      if (deterministic.log(deterministic.isPlayback() || !key.isValid())) continue;
      Integer handler_key = null;
      if (!deterministic.isPlayback()) handler_key = (Integer) key.attachment();
      handler_key = deterministic.log(handler_key);
      Handler handler = handler_map.get(handler_key);
      if (handler == null) continue;
      try {
        handler.handle();
      } catch (IOException e) {
        try {
          handler.handleError(e);
        } finally {
          cancelKey(key);
        }
      }
    }
  }

  @Override
  public void close() {
    synchronized (actionLock) {
      closed = true;
      pendingActions.clear();
      selector.wakeup();
    }
    synchronized (selectorLock) {
      TaskThread currentTaskThread = task_thread;
      if (currentTaskThread != null) {
        currentTaskThread.close();
        task_thread = null;
      }
      if (selector.isOpen()) {
        for (SelectionKey key : selector.keys()) {
          try {
            key.channel().close();
          } catch (IOException e) {
            java.util.logging.Logger.getLogger(NetworkSelector.class.getName())
                .log(java.util.logging.Level.FINE, "Error closing channel", e);
          }
        }
        try {
          selector.close();
        } catch (IOException e) {
          java.util.logging.Logger.getLogger(NetworkSelector.class.getName())
              .log(java.util.logging.Level.FINE, "Error closing selector", e);
        }
      }
      handler_map.clear();
      heartbeatSendDeadlines.clear();
      heartbeatSendQueue.clear();
      heartbeatTimeoutDeadlines.clear();
      heartbeatTimeoutQueue.clear();
    }
  }

  /// A scheduled deadline for one connection.
  private record Deadline(FramedConnection<?, ?> connection, long deadline, long sequence) {}
}
