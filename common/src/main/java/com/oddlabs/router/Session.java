package com.oddlabs.router;

import com.oddlabs.net.EncodedMessage;
import com.oddlabs.router.wire.RouterEvent;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/// Tracks participants, heartbeat timing, and checksum verification for a single router game session.
final class Session {
  private final SessionInfo info;
  private final SessionID session_id;
  private final Logger logger;
  private final Set<RouterSessionClient> players = new HashSet<>();
  private final Map<RouterSessionClient, Deque<Integer>> checksums = new HashMap<>();
  private final SessionManager manager;
  private long initial_time;

  private boolean started;

  Session(Logger logger, SessionID session_id, SessionInfo info, SessionManager manager) {
    this.logger = logger;
    this.manager = manager;
    this.session_id = session_id;
    this.info = info;
  }

  SessionInfo getInfo() {
    return info;
  }

  SessionID getSessionId() {
    return session_id;
  }

  boolean hasClient(int clientId) {
    for (RouterSessionClient client : players) {
      if (client.hasClientId(clientId)) {
        return true;
      }
    }
    return false;
  }

  void addChecksum(RouterSessionClient client, int checksum) {
    checksums.computeIfAbsent(client, _ -> new ArrayDeque<>()).add(checksum);
    checksum();
  }

  void removePlayer(RouterSessionClient client) {
    players.remove(client);
    checksums.remove(client);
    manager.unregisterClient(client);
    if (getNumPlayers() == 0) {
      manager.remove(this);
    }
    checksum();
  }

  void checksum() {
    while (!players.isEmpty()) {
      Map<Integer, Integer> checksumToCount = new HashMap<>();
      int bestChecksum = 0;
      int bestChecksumCount = 0;
      boolean missingChecksum = false;
      for (RouterSessionClient client : players) {
        Deque<Integer> clientChecksums = checksums.get(client);
        if (clientChecksums == null || clientChecksums.isEmpty()) {
          missingChecksum = true;
          continue;
        }
        int clientChecksum = clientChecksums.getFirst();
        int count = checksumToCount.merge(clientChecksum, 1, Integer::sum);
        if (bestChecksumCount < count) {
          bestChecksum = clientChecksum;
          bestChecksumCount = count;
        }
      }
      if (checksumToCount.size() <= 1) {
        if (!missingChecksum && !checksumToCount.isEmpty()) {
          for (RouterSessionClient client : players) {
            Deque<Integer> clientChecksums = checksums.get(client);
            if (clientChecksums != null) {
              clientChecksums.removeFirst();
            }
          }
          continue;
        }
        return;
      }
      List<RouterSessionClient> clientsToBeKicked = new ArrayList<>();
      for (RouterSessionClient client : players) {
        Deque<Integer> clientChecksums = checksums.get(client);
        if (clientChecksums == null || clientChecksums.isEmpty()) {
          continue;
        }
        int clientChecksum = missingChecksum ? clientChecksums.getFirst() : clientChecksums.removeFirst();
        if (clientChecksum != bestChecksum) {
          logger.log(
              Level.WARNING,
              "Kicking client because of checksum error: {0} != {1}",
              new Object[] {clientChecksum, bestChecksum});
          clientsToBeKicked.add(client);
        }
      }
      for (RouterSessionClient client : clientsToBeKicked) {
        client.doError(true, new IOException("Checksum mismatch"));
      }
      if (missingChecksum || clientsToBeKicked.isEmpty()) {
        return;
      }
    }
  }

  void addPlayer(RouterSessionClient client) {
    players.add(client);
    if (info.numParticipants() == players.size()) {
      start();
    }
  }

  int getNextMillis() {
    return manager.getNextMillis(this);
  }

  void startTimeout(RouterSessionClient client) {
    manager.startTimeout(client);
  }

  void broadcast(RouterEvent event) {
    EncodedMessage<RouterEvent> encoded;
    try {
      encoded = Router.encodeEvent(event);
    } catch (IOException e) {
      logger.log(Level.SEVERE, "Failed to encode RouterEvent for session broadcast", e);
      for (RouterSessionClient client : List.copyOf(players)) {
        client.doError(false, e);
      }
      return;
    }
    for (RouterSessionClient client : players) {
      client.sendEncodedEvent(encoded);
    }
  }

  private void start() {
    this.started = true;
    broadcast(new RouterEvent.Start());
    this.initial_time = manager.start(this);
  }

  long getInitialTime() {
    return initial_time;
  }

  boolean isComplete() {
    return started;
  }

  void forEachPlayer(Consumer<RouterSessionClient> action) {
    for (RouterSessionClient client : players) {
      action.accept(client);
    }
  }

  int getNumPlayers() {
    return players.size();
  }

  @Override
  public String toString() {
    String result = "(Session: info = " + info + " players : (";
    result += players.stream().map(RouterSessionClient::toString).collect(Collectors.joining(" "));
    return result + "))";
  }
}
