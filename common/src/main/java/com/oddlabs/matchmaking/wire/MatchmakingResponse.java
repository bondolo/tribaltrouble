package com.oddlabs.matchmaking.wire;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.SerdePayload;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Sealed hierarchy of frames sent from the matchmaking server to connected clients.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface MatchmakingResponse
    permits MatchmakingResponse.LoginOk,
        MatchmakingResponse.LoginError,
        MatchmakingResponse.UnsupportedProtocolVersion,
        MatchmakingResponse.UpdateProfileList,
        MatchmakingResponse.UpdateProfile,
        MatchmakingResponse.CreateProfileSuccess,
        MatchmakingResponse.CreateProfileError,
        MatchmakingResponse.JoiningChatRoom,
        MatchmakingResponse.ChatRoomUsers,
        MatchmakingResponse.ChatRoomMessage,
        MatchmakingResponse.PrivateMessage,
        MatchmakingResponse.ReceiveInfo,
        MatchmakingResponse.ErrorResponse,
        MatchmakingResponse.UpdateStart,
        MatchmakingResponse.UpdateGameList,
        MatchmakingResponse.UpdateChatRoomList,
        MatchmakingResponse.UpdateRankingList,
        MatchmakingResponse.UpdateComplete,
        MatchmakingResponse.GameWonAck,
        MatchmakingResponse.TunnelOpened,
        MatchmakingResponse.TunnelClosed,
        MatchmakingResponse.TunnelAccepted,
        MatchmakingResponse.ReceiveTunnelPayload {

  @Serdeable
  @JsonTypeName("LoginOk")
  record LoginOk(String username, int hostId) implements MatchmakingResponse {
    public LoginOk {
      Objects.requireNonNull(username, "username");
    }
  }

  @Serdeable
  @JsonTypeName("LoginError")
  record LoginError(MatchmakingError error) implements MatchmakingResponse {
    public LoginError {
      Objects.requireNonNull(error, "error");
    }
  }

  @Serdeable
  @JsonTypeName("UnsupportedProtocolVersion")
  record UnsupportedProtocolVersion(int expectedVersion, int actualVersion) implements MatchmakingResponse {}

  @Serdeable
  @JsonTypeName("UpdateProfileList")
  record UpdateProfileList(List<Profile> profiles, @Nullable String lastProfileNick) implements MatchmakingResponse {
    public UpdateProfileList {
      profiles = List.copyOf(profiles);
    }
  }

  @Serdeable
  @JsonTypeName("UpdateProfile")
  record UpdateProfile(Profile profile) implements MatchmakingResponse {
    public UpdateProfile {
      Objects.requireNonNull(profile, "profile");
    }
  }

  @Serdeable
  @JsonTypeName("CreateProfileSuccess")
  record CreateProfileSuccess() implements MatchmakingResponse {}

  @Serdeable
  @JsonTypeName("CreateProfileError")
  record CreateProfileError(MatchmakingError error) implements MatchmakingResponse {
    public CreateProfileError {
      Objects.requireNonNull(error, "error");
    }
  }

  @Serdeable
  @JsonTypeName("JoiningChatRoom")
  record JoiningChatRoom(String roomName) implements MatchmakingResponse {
    public JoiningChatRoom {
      Objects.requireNonNull(roomName, "roomName");
    }
  }

  @Serdeable
  @JsonTypeName("ChatRoomUsers")
  record ChatRoomUsers(List<ChatRoomUser> users) implements MatchmakingResponse {
    public ChatRoomUsers {
      users = List.copyOf(users);
    }
  }

  @Serdeable
  @JsonTypeName("ChatRoomMessage")
  record ChatRoomMessage(String nick, String message) implements MatchmakingResponse {
    public ChatRoomMessage {
      Objects.requireNonNull(nick, "nick");
      Objects.requireNonNull(message, "message");
    }
  }

  @Serdeable
  @JsonTypeName("PrivateMessage")
  record PrivateMessage(String nick, String message) implements MatchmakingResponse {
    public PrivateMessage {
      Objects.requireNonNull(nick, "nick");
      Objects.requireNonNull(message, "message");
    }
  }

  @Serdeable
  @JsonTypeName("ReceiveInfo")
  record ReceiveInfo(Profile profile) implements MatchmakingResponse {
    public ReceiveInfo {
      Objects.requireNonNull(profile, "profile");
    }
  }

  @Serdeable
  @JsonTypeName("Error")
  record ErrorResponse(MatchmakingError error) implements MatchmakingResponse {
    public ErrorResponse {
      Objects.requireNonNull(error, "error");
    }
  }

  @Serdeable
  @JsonTypeName("UpdateStart")
  record UpdateStart(MatchmakingListType listType) implements MatchmakingResponse {
    public UpdateStart {
      Objects.requireNonNull(listType, "listType");
    }
  }

  @Serdeable
  @JsonTypeName("UpdateGameList")
  record UpdateGameList(List<GameHost> games) implements MatchmakingResponse {
    public UpdateGameList {
      games = List.copyOf(games);
    }
  }

  @Serdeable
  @JsonTypeName("UpdateChatRoomList")
  record UpdateChatRoomList(List<ChatRoomEntry> chatRooms) implements MatchmakingResponse {
    public UpdateChatRoomList {
      chatRooms = List.copyOf(chatRooms);
    }
  }

  @Serdeable
  @JsonTypeName("UpdateRankingList")
  record UpdateRankingList(List<RankingEntry> rankings) implements MatchmakingResponse {
    public UpdateRankingList {
      rankings = List.copyOf(rankings);
    }
  }

  @Serdeable
  @JsonTypeName("UpdateComplete")
  record UpdateComplete(int nextUpdateKey) implements MatchmakingResponse {}

  @Serdeable
  @JsonTypeName("GameWonAck")
  record GameWonAck() implements MatchmakingResponse {}

  @Serdeable
  @JsonTypeName("TunnelOpened")
  record TunnelOpened(HostSequenceID from, Profile profile) implements MatchmakingResponse {
    public TunnelOpened {
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(profile, "profile");
    }
  }

  @Serdeable
  @JsonTypeName("TunnelClosed")
  record TunnelClosed(HostSequenceID from) implements MatchmakingResponse {
    public TunnelClosed {
      Objects.requireNonNull(from, "from");
    }
  }

  @Serdeable
  @JsonTypeName("TunnelAccepted")
  record TunnelAccepted(HostSequenceID from) implements MatchmakingResponse {
    public TunnelAccepted {
      Objects.requireNonNull(from, "from");
    }
  }

  @Serdeable
  @JsonTypeName("ReceiveTunnelPayload")
  record ReceiveTunnelPayload(HostSequenceID from, SerdePayload payload) implements MatchmakingResponse {
    public ReceiveTunnelPayload {
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(payload, "payload");
    }
  }
}
