package com.oddlabs.tt.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/// Verifies [MatchmakingClient] match lifecycle notifications and acknowledgement state transitions.
final class MatchmakingClientTest {
  private record RecordedCall(String method, List<Object> args) {}

  private static MatchmakingServerInterface recordingServer(List<RecordedCall> calls) {
    return (MatchmakingServerInterface)
        Proxy.newProxyInstance(
            MatchmakingServerInterface.class.getClassLoader(),
            new Class<?>[] {MatchmakingServerInterface.class},
            (_, method, args) -> {
              calls.add(new RecordedCall(method.getName(), args != null ? Arrays.asList(args) : List.of()));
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
    List<RecordedCall> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      assertTrue(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());

      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());
      assertEquals(List.of("gameWonNotify"), calls.stream().map(RecordedCall::method).toList());

      client.gameWonAck();
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void notifyGameStartedClearsStaleWaitingForGameWonAck() throws IOException {
    List<RecordedCall> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.notifyGameStarted(new GameSession(1, new Participant[0], true));
      assertFalse(client.isWaitingForGameWonAck());
      assertEquals(List.of("gameWonNotify", "gameStartedNotify"), calls.stream().map(RecordedCall::method).toList());
    }
  }

  @Test
  void closeClearsWaitingForGameWonAck() throws IOException {
    List<RecordedCall> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      client.notifyGameWon();
      assertTrue(client.isWaitingForGameWonAck());

      client.close();
      assertFalse(client.isConnected());
      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void matchNotificationsWhenDisconnectedAreNoOps() throws IOException {
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network);

      client.notifyFreeQuitStop();
      client.updateGameStatus(100, new int[] {1, 0});
      client.notifyGameQuit("PlayerA");
      client.notifyGameLost();
      client.notifyGameStarted(new GameSession(1, new Participant[0], false));

      assertFalse(client.isWaitingForGameWonAck());
    }
  }

  @Test
  void matchNotificationsForwardArgumentsWhenConnected() throws IOException {
    List<RecordedCall> calls = new ArrayList<>();
    try (Network network = new Network(new NetworkSelector(new NotDeterministic()))) {
      MatchmakingClient client = new MatchmakingClient(network, recordingServer(calls));
      int[] status = {3, 1};

      client.notifyFreeQuitStop();
      client.updateGameStatus(200, status);
      client.notifyGameQuit("Viking1");
      client.notifyGameLost();

      assertEquals(4, calls.size());
      assertEquals(new RecordedCall("freeQuitStopNotify", List.of()), calls.get(0));
      assertEquals("updateGameStatus", calls.get(1).method());
      assertEquals(200, calls.get(1).args().get(0));
      assertArrayEquals(status, (int[]) calls.get(1).args().get(1));
      assertEquals(new RecordedCall("gameQuitNotify", List.of("Viking1")), calls.get(2));
      assertEquals(new RecordedCall("gameLostNotify", List.of()), calls.get(3));
    }
  }
}
