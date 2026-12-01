package com.oddlabs.matchmaking;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.SerdePayload;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Objects;

/// Sealed hierarchy of frames sent from a client to the matchmaking server.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface MatchmakingRequest
    permits MatchmakingRequest.LoginRequest,
        MatchmakingRequest.CreateUser,
        MatchmakingRequest.LoginAsGuest,
        MatchmakingRequest.RequestProfiles,
        MatchmakingRequest.SetProfile,
        MatchmakingRequest.CreateProfile,
        MatchmakingRequest.DeleteProfile,
        MatchmakingRequest.LogPriority,
        MatchmakingRequest.RegisterGame,
        MatchmakingRequest.UnregisterGame,
        MatchmakingRequest.SendRoomMessage,
        MatchmakingRequest.SendPrivateMessage,
        MatchmakingRequest.JoinRoom,
        MatchmakingRequest.LeaveRoom,
        MatchmakingRequest.RequestInfo,
        MatchmakingRequest.RequestList,
        MatchmakingRequest.OpenTunnel,
        MatchmakingRequest.AcceptTunnel,
        MatchmakingRequest.CloseTunnel,
        MatchmakingRequest.RouteTunnelPayload,
        MatchmakingRequest.GameStarted,
        MatchmakingRequest.GameQuit,
        MatchmakingRequest.FreeQuitStop,
        MatchmakingRequest.GameLost,
        MatchmakingRequest.GameWon,
        MatchmakingRequest.UpdateGameStatus {
  int PROTOCOL_VERSION = 1;

  @Serdeable
  @JsonTypeName("Login")
  record LoginRequest(int protocolVersion, Login login, String localAddress, int revision)
      implements MatchmakingRequest {
    public LoginRequest {
      Objects.requireNonNull(login, "login");
      Objects.requireNonNull(localAddress, "localAddress");
    }

    public LoginRequest(Login login, String localAddress, int revision) {
      this(PROTOCOL_VERSION, login, localAddress, revision);
    }
  }

  @Serdeable
  @JsonTypeName("CreateUser")
  record CreateUser(int protocolVersion, Login login, LoginDetails loginDetails, String localAddress, int revision)
      implements MatchmakingRequest {
    public CreateUser {
      Objects.requireNonNull(login, "login");
      Objects.requireNonNull(loginDetails, "loginDetails");
      Objects.requireNonNull(localAddress, "localAddress");
    }

    public CreateUser(Login login, LoginDetails loginDetails, String localAddress, int revision) {
      this(PROTOCOL_VERSION, login, loginDetails, localAddress, revision);
    }
  }

  @Serdeable
  @JsonTypeName("LoginAsGuest")
  record LoginAsGuest(int protocolVersion, String localAddress, int revision) implements MatchmakingRequest {
    public LoginAsGuest {
      Objects.requireNonNull(localAddress, "localAddress");
    }

    public LoginAsGuest(String localAddress, int revision) {
      this(PROTOCOL_VERSION, localAddress, revision);
    }
  }

  @Serdeable
  @JsonTypeName("RequestProfiles")
  record RequestProfiles() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("SetProfile")
  record SetProfile(String nick) implements MatchmakingRequest {
    public SetProfile {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("CreateProfile")
  record CreateProfile(String nick) implements MatchmakingRequest {
    public CreateProfile {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("DeleteProfile")
  record DeleteProfile(String nick) implements MatchmakingRequest {
    public DeleteProfile {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("LogPriority")
  record LogPriority(String nick, int priority) implements MatchmakingRequest {
    public LogPriority {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("RegisterGame")
  record RegisterGame(SerdePayload game) implements MatchmakingRequest {
    public RegisterGame {
      Objects.requireNonNull(game, "game");
    }
  }

  @Serdeable
  @JsonTypeName("UnregisterGame")
  record UnregisterGame() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("SendRoomMessage")
  record SendRoomMessage(String message) implements MatchmakingRequest {
    public SendRoomMessage {
      Objects.requireNonNull(message, "message");
    }
  }

  @Serdeable
  @JsonTypeName("SendPrivateMessage")
  record SendPrivateMessage(String nick, String message) implements MatchmakingRequest {
    public SendPrivateMessage {
      Objects.requireNonNull(nick, "nick");
      Objects.requireNonNull(message, "message");
    }
  }

  @Serdeable
  @JsonTypeName("JoinRoom")
  record JoinRoom(String roomName) implements MatchmakingRequest {
    public JoinRoom {
      Objects.requireNonNull(roomName, "roomName");
    }
  }

  @Serdeable
  @JsonTypeName("LeaveRoom")
  record LeaveRoom() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("RequestInfo")
  record RequestInfo(String nick) implements MatchmakingRequest {
    public RequestInfo {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("RequestList")
  record RequestList(MatchmakingListType listType, int updateKey) implements MatchmakingRequest {
    public RequestList {
      Objects.requireNonNull(listType, "listType");
    }
  }

  @Serdeable
  @JsonTypeName("OpenTunnel")
  record OpenTunnel(int hostId, int sequenceId) implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("AcceptTunnel")
  record AcceptTunnel(HostSequenceID tunnelId) implements MatchmakingRequest {
    public AcceptTunnel {
      Objects.requireNonNull(tunnelId, "tunnelId");
    }
  }

  @Serdeable
  @JsonTypeName("CloseTunnel")
  record CloseTunnel(HostSequenceID tunnelId) implements MatchmakingRequest {
    public CloseTunnel {
      Objects.requireNonNull(tunnelId, "tunnelId");
    }
  }

  @Serdeable
  @JsonTypeName("RouteTunnelPayload")
  record RouteTunnelPayload(HostSequenceID tunnelId, SerdePayload payload) implements MatchmakingRequest {
    public RouteTunnelPayload {
      Objects.requireNonNull(tunnelId, "tunnelId");
      Objects.requireNonNull(payload, "payload");
    }
  }

  @Serdeable
  @JsonTypeName("GameStarted")
  record GameStarted(GameSession gameSession) implements MatchmakingRequest {
    public GameStarted {
      Objects.requireNonNull(gameSession, "gameSession");
    }
  }

  @Serdeable
  @JsonTypeName("GameQuit")
  record GameQuit(String nick) implements MatchmakingRequest {
    public GameQuit {
      Objects.requireNonNull(nick, "nick");
    }
  }

  @Serdeable
  @JsonTypeName("FreeQuitStop")
  record FreeQuitStop() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("GameLost")
  record GameLost() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("GameWon")
  record GameWon() implements MatchmakingRequest {}

  @Serdeable
  @JsonTypeName("UpdateGameStatus")
  record UpdateGameStatus(int tick, List<Integer> status) implements MatchmakingRequest {
    public UpdateGameStatus {
      status = List.copyOf(status);
    }
  }
}
