package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Receives matchmaking list, profile, login, and chat-room state changes.
public interface MatchmakingListener extends ErrorListener {
  void clearList(MatchmakingListType listType);

  void receivedGameList(List<HostedGame> games);

  void receivedChatRoomList(List<ChatRoomEntry> chatRooms);

  void receivedRankingList(List<RankingEntry> rankings);

  void loggedIn();

  void loginError(MatchmakingError error);

  void receivedProfiles(List<Profile> profiles, @Nullable String last_nick);

  void joinedChat(ChatRoomInfo info);

  void updateChatRoom(ChatRoomInfo info);
}
