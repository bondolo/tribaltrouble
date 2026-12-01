package com.oddlabs.tt.client.match;

import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.net.GameNetwork;
import com.oddlabs.tt.simulation.landscape.IslandConfig;

/// Multiplayer lobby form callback to receive notification when a game connection completes.
public interface MultiplayerLobby {
  void createGameMenu(GameNetwork game_network, Game game, IslandConfig islandConfig, int player_slot);
}
