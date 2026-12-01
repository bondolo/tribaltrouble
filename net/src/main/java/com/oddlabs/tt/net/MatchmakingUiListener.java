package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.MatchmakingError;

/// Interface for receiving matchmaking status, error, and profile display events.
public interface MatchmakingUiListener {
  void onProfileReceived(String profileInfo);

  void onErrorReceived(MatchmakingError error);
}
