package com.oddlabs.tt.net;

import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerCommand;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import java.util.ArrayDeque;
import java.util.Deque;

/// Peer endpoint managing scheduled lockstep [PlayerCommand] execution and peer-to-peer messages for a player.
final class Peer {
  private final int peerIndex;
  private final Player player;
  private final PeerHub peerHub;
  private final Deque<ScheduledCommandEntry> commandQueue = new ArrayDeque<>();

  Peer(PeerHub peerHub, int peerIndex, Player player) {
    this.peerIndex = peerIndex;
    this.peerHub = peerHub;
    this.player = player;
  }

  int getPeerIndex() {
    return peerIndex;
  }

  @Override
  public String toString() {
    return "player: " + player;
  }

  void addCommand(int tick, PlayerCommand command) {
    commandQueue.add(new ScheduledCommandEntry(tick, command));
  }

  void executeEvents(int tick) {
    while (!commandQueue.isEmpty()) {
      ScheduledCommandEntry entry = commandQueue.peek();
      if (entry.tick() > tick) {
        return;
      }
      commandQueue.remove();
      player.getCommandDispatcher().execute(entry.command());
    }
  }

  void handlePeerMessage(PeerHubMessage message) {
    switch (message) {
      case PeerHubMessage.Chat(String text, boolean team) ->
          peerHub.receiveChat(player.getPlayerInfo().name(), text, team);
      case PeerHubMessage.Beacon(float x, float y) -> peerHub.receiveBeacon(x, y, player.getPlayerInfo().name());
    }
  }

  PlayerInfo getPlayerInfo() {
    return player.getPlayerInfo();
  }

  Player getPlayer() {
    return player;
  }

  private record ScheduledCommandEntry(int tick, PlayerCommand command) {}
}
