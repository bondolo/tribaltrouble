package com.oddlabs.matchmaking;

/// Protocol and room validation constants shared between matchmaking clients and servers.
public final class MatchmakingConstants {
  public static final int MATCHMAKING_SERVER_PORT = 33214;

  public static final int MIN_PLAYERS = 1;
  public static final int MAX_PLAYERS = 6;
  public static final int MIN_ROOM_NAME_LENGTH = 1;
  public static final int MAX_ROOM_NAME_LENGTH = 20;
  public static final int MAX_ROOM_USERS = 50;
  public static final String ALLOWED_ROOM_CHARS =
      "abcdefghijklmnopqrstuvwxyzæøåABCDEFGHIJKLMNOPQRSTUVWXYZÆØÅ0123456789èéêëìíîïðñòóôõöùúûüýÿ-_,.:;?+={}[]()/&%#!<\\>'*";

  private MatchmakingConstants() {}
}
