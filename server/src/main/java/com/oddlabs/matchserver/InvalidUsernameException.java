package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.MatchmakingError;

/// Exception thrown when a requested username or profile nick violates matchmaking validation rules.
final class InvalidUsernameException extends Exception {
  private final MatchmakingError error;

  InvalidUsernameException(MatchmakingError error) {
    this.error = error;
  }

  MatchmakingError getError() {
    return error;
  }
}
