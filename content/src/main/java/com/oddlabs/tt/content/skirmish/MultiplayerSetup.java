package com.oddlabs.tt.content.skirmish;

import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.landscape.WorldParameters;

/// Defines a complete multiplayer match setup composing WorldParameters, Game, IslandConfig, and player info.
public record MultiplayerSetup(
    WorldParameters worldParameters, Game game, IslandConfig islandConfig, Tribe player0Tribe, int player0Team) {}
