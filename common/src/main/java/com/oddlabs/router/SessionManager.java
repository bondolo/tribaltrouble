package com.oddlabs.router;

import com.oddlabs.net.TimeManager;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/// Manages active lockstep [Session] lifecycles and schedules heartbeat timeouts.
final class SessionManager {
  private final Map<SessionID, Session> id_to_session = new HashMap<>();
  private final SortedMap<Timeout, RouterSessionClient> timeouts = new TreeMap<>();
  private final Map<RouterSessionClient, Timeout> client_to_timeout = new HashMap<>();
  private final TimeManager time_manager;
  private final Logger logger;

  private int internal_session_id;

  SessionManager(TimeManager time_manager, Logger logger) {
    this.logger = logger;
    this.time_manager = time_manager;
  }

  Session get(SessionID session_id, SessionInfo session_info, int client_id) {
    if (session_info.numParticipants() <= 0 || session_info.millisecondsPerHeartbeat() <= 0) {
      throw new IllegalArgumentException("Invalid SessionInfo: " + session_info);
    }
    if (client_id < 0 || client_id >= session_info.numParticipants()) {
      throw new IllegalArgumentException(
          "client_id out of range: " + client_id + " for " + session_info.numParticipants() + " participants");
    }
    Session session = id_to_session.get(session_id);
    if (session == null) {
      session = new Session(logger, session_id, session_info, this);
      id_to_session.put(session_id, session);
      logger.log(Level.INFO, "Creating session: {0}", session);
    } else {
      if (!session.getInfo().equals(session_info) || session.hasClient(client_id)) {
        throw new IllegalArgumentException(
            "SessionInfo mismatch " + session.getInfo() + " != " + session_info + " client_id = " + client_id);
      }
    }
    return session;
  }

  long getNextTimeout() {
    if (timeouts.isEmpty()) {
      return 0;
    }
    Timeout timeout = timeouts.firstKey();
    long timeout_value = timeout.nextTimeout() - time_manager.getMillis();
    return Math.max(1, timeout_value);
  }

  void process() {
    long millis = time_manager.getMillis();
    while (!timeouts.isEmpty()) {
      Timeout timeout = timeouts.firstKey();
      RouterSessionClient client = timeouts.get(timeout);
      Session session = client.getSession();
      if (session != null && session.getNumPlayers() > 0) {
        if (!heartbeat(timeout.nextTimeout(), session, client, millis)) {
          return;
        }
      }
      boolean removed = timeouts.remove(timeout) != null;
      client_to_timeout.remove(client, timeout);
      assert removed;
    }
  }

  private boolean heartbeat(long next_timeout, Session session, RouterSessionClient client, long millis) {
    if (millis < next_timeout) {
      return false;
    }
    client.heartbeat(doComputeNextMillis(session, millis));
    return true;
  }

  private void registerTimeout(RouterSessionClient client, Session session, long millis) {
    unregisterClient(client);
    Timeout timeout = new Timeout(internal_session_id++, millis + session.getInfo().millisecondsPerHeartbeat());
    client_to_timeout.put(client, timeout);
    timeouts.put(timeout, client);
  }

  void unregisterClient(RouterSessionClient client) {
    Timeout existing = client_to_timeout.remove(client);
    if (existing != null) {
      timeouts.remove(existing);
    }
  }

  long start(Session session) {
    remove(session);
    long initial_time = time_manager.getMillis();
    session.forEachPlayer(client -> registerTimeout(client, session, initial_time));
    logger.log(Level.INFO, "Started session: {0}", session);
    return initial_time;
  }

  void remove(Session session) {
    id_to_session.remove(session.getSessionId());
    logger.log(Level.INFO, "Removing session: {0}", session);
  }

  int getNextMillis(Session session) {
    long millis = time_manager.getMillis();
    session.forEachPlayer(this::unregisterClient);
    return doComputeNextMillis(session, millis);
  }

  void startTimeout(RouterSessionClient client) {
    Session session = client.getSession();
    if (session == null) {
      unregisterClient(client);
      return;
    }
    registerTimeout(client, session, time_manager.getMillis());
  }

  private static int doComputeNextMillis(Session session, long millis) {
    return (int) (millis - session.getInitialTime());
  }

  record Timeout(int id, long nextTimeout) implements Comparable<Timeout> {
    @Override
    public int compareTo(Timeout other) {
      int diff = Long.compare(nextTimeout, other.nextTimeout);
      return diff != 0 ? diff : Integer.compare(id, other.id);
    }
  }
}
