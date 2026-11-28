package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.event.NotDeterministic;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.MatchmakingServerInterface;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.net.NetworkSelector;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/// Verifies [MatchmakingClient] game-won acknowledgement state transitions.
final class MatchmakingClientTest {
  private static MatchmakingServerInterface recordingServer(List<String> calls) {
    return (MatchmakingServerInterface)
        Proxy.newProxyInstance(
            MatchmakingServerInterface.class.getClassLoader(),
            new Class<?>[] {MatchmakingServerInterface.class},
            (_, method, _) -> {
              calls.add(method.getName());
              return null;
            });
  }

  @Test
  void notifyGameWonWhenDisconnectedIsNoOp() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network);
      assertFalse(client.isWaitingForGameWonAck());

      client.notifyGameWon();
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void notifyGameWonAndAckLifecycle() throws IOException {
    List<String> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      assertTrue(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());

      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());
      assertEquals(List.of("gameWonNotify"), calls);

      client.gameWonAck();
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void notifyGameStartedClearsStaleWaitingForGameWonAck() throws IOException {
    List<String> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.notifyGameStarted(new GameSession(1, new Participant[0], true));
      assertFalse(client.isWaitingForGameWonAck());
      assertEquals(List.of("gameWonNotify", "gameStartedNotify"), calls);
    }
  }

  @Test
  void closeClearsWaitingForGameWonAck() throws IOException {
    List<String> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.close();
      assertFalse(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());
    }
  }
}
