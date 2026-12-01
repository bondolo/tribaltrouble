package com.oddlabs.tt.net;

import com.oddlabs.tt.base.matchmaking.Game;

/// Game advertised by the matchmaking server together with its host identity.
public record HostedGame(Game game, int hostId, int revision) {}
