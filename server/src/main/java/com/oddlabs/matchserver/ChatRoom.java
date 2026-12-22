package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.MatchmakingConstants;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.wire.MatchmakingResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/// Matchmaking chat room tracking active users and broadcasting membership and messages.
final class ChatRoom {
  private final MatchmakingServer server;
  private final Set<Client> users = new HashSet<>();
  private final String name;

  ChatRoom(MatchmakingServer server, String name) {
    this.server = server;
    this.name = name;
  }

  static boolean isNameValid(String name) {
    return name.length() <= MatchmakingConstants.MAX_ROOM_NAME_LENGTH
        && name.length() >= MatchmakingConstants.MIN_ROOM_NAME_LENGTH
        && areCharactersValid(name);
  }

  private static boolean areCharactersValid(String name) {
    for (int i = 0; i < name.length(); i++) {
      if (MatchmakingConstants.ALLOWED_ROOM_CHARS.indexOf(name.charAt(i)) == -1) {
        return false;
      }
    }
    return true;
  }

  boolean join(Client client) {
    if (users.size() >= MatchmakingConstants.MAX_ROOM_USERS) {
      return false;
    }
    users.add(client);
    sendUsers();
    return true;
  }

  void sendUsers() {
    List<ChatRoomUser> chatRoomUsers = new ArrayList<>(users.size());
    for (Client client : users) {
      Profile profile = client.getProfile();
      if (profile != null) {
        chatRoomUsers.add(new ChatRoomUser(profile.nick(), client.isPlaying()));
      }
    }
    MatchmakingResponse response = new MatchmakingResponse.ChatRoomUsers(chatRoomUsers);
    for (Client client : users) {
      client.send(response);
    }
  }

  void sendMessage(String owner, String msg) {
    MatchmakingResponse response = new MatchmakingResponse.ChatRoomMessage(owner, msg);
    for (Client client : users) {
      client.send(response);
    }
  }

  Set<Client> getUsers() {
    return users;
  }

  void leave(Client client) {
    if (users.remove(client)) {
      if (users.isEmpty()) {
        server.removeChatRoom(getName());
      } else {
        sendUsers();
      }
    }
  }

  String getName() {
    return name;
  }
}
