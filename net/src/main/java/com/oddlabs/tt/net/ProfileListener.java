package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.MatchmakingError;

/// Receives the result of a matchmaking profile creation request.
public interface ProfileListener {
  void success();

  void error(MatchmakingError error);
}
