package com.oddlabs.tt.net;

import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import java.util.List;

/// Listener interface receiving game lobby configuration events.
public interface ConfigurationListener extends ErrorListener {
  default void connected(Client client, Game game, IslandConfig islandConfig, int player_slot) {
    throw new IllegalStateException("ConfigurationListener does not handle a game-backed connection");
  }

  default void connectedWithoutGame(Client client, IslandConfig islandConfig, int player_slot) {
    throw new IllegalStateException("ConfigurationListener does not handle a connection without a game");
  }

  void setPlayers(List<PlayerSlot> players);

  void gameStarted(LoadCallback<?, ?> loadCallback);
}
