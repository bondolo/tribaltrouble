package com.oddlabs.matchmaking;

/// Error reasons reported by the matchmaking server for authentication, profiles, and chat rooms.
public enum MatchmakingError {
  USERNAME_TOO_MANY,
  PROFILE_GUEST,
  USERNAME_ALREADY_EXISTS,
  USERNAME_INVALID_CHARACTERS,
  USERNAME_TOO_LONG,
  USERNAME_TOO_SHORT,
  USER_INVALID_EMAIL,
  USER_NO_SUCH_USER,
  USER_VERSION_TOO_OLD,
  CHAT_TOO_MANY_USERS,
  CHAT_INVALID_NAME,
  CHAT_NO_SUCH_NICK
}
