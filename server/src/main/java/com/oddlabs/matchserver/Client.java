package com.oddlabs.matchserver;

import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.tt.base.matchmaking.Game;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;
import org.jspecify.annotations.Nullable;

/// Connected client session handling matchmaking, chat rooms, and game tunneling.
final class Client {
  private static final int CHUNK_SIZE = 10;
  private static final SerdeMessageCodec<Game> GAME_CODEC = new SerdeMessageCodec<>(Game.class);

  private static int current_random_seed = 1;

  private final MatchmakingServer server;
  private final MessageChannel<MatchmakingResponse, MatchmakingRequest> channel;
  private final Map<HostSequenceID, Client> tunnels = new HashMap<>();
  private final InetAddress remote_address;
  private final String local_remote_address;
  private final int host_id;

  private final Random random = new Random(current_random_seed++);
  private int update_key = 0;

  private final int revision;
  private final String username;
  private final boolean guest;
  private @Nullable Profile active_profile;

  private @Nullable Game current_game;
  private int current_game_id = -1;
  private @Nullable TimestampedGameSession current_session;
  private @Nullable ChatRoom current_room;
  private boolean closed;

  Client(
      MatchmakingServer server,
      MessageChannel<MatchmakingResponse, MatchmakingRequest> channel,
      InetAddress remote_address,
      String local_remote_address,
      String username,
      boolean guest,
      int revision,
      int host_id) {
    this.channel = channel;
    this.server = server;
    this.remote_address = remote_address;
    this.local_remote_address = local_remote_address;
    this.username = username;
    this.guest = guest;
    this.revision = revision;
    this.host_id = host_id;
  }

  void send(MatchmakingResponse response) {
    channel.send(response);
  }

  void handleRequest(MatchmakingRequest request) {
    switch (request) {
      case MatchmakingRequest.LoginRequest _, MatchmakingRequest.CreateUser _, MatchmakingRequest.LoginAsGuest _ -> {
        MatchmakingServer.getLogger().warning("Duplicate auth request from " + username);
        close();
      }
      case MatchmakingRequest.RequestProfiles _ -> requestProfiles();
      case MatchmakingRequest.SetProfile req -> setProfile(req.nick());
      case MatchmakingRequest.CreateProfile req -> createProfile(req.nick());
      case MatchmakingRequest.DeleteProfile req -> deleteProfile(req.nick());
      case MatchmakingRequest.LogPriority req -> logPriority(req.nick(), req.priority());
      case MatchmakingRequest.RegisterGame req -> registerGame(req.game());
      case MatchmakingRequest.UnregisterGame _ -> unregisterGame();
      case MatchmakingRequest.SendRoomMessage req -> sendMessageToRoom(req.message());
      case MatchmakingRequest.SendPrivateMessage req -> sendPrivateMessage(req.nick(), req.message());
      case MatchmakingRequest.JoinRoom req -> joinRoom(req.roomName());
      case MatchmakingRequest.LeaveRoom _ -> leaveRoom();
      case MatchmakingRequest.RequestInfo req -> requestInfo(req.nick());
      case MatchmakingRequest.RequestList req -> requestList(req.listType(), req.updateKey());
      case MatchmakingRequest.OpenTunnel req -> openTunnel(req.hostId(), req.sequenceId());
      case MatchmakingRequest.AcceptTunnel req -> acceptTunnel(req.tunnelId());
      case MatchmakingRequest.CloseTunnel req -> closeTunnel(req.tunnelId());
      case MatchmakingRequest.RouteTunnelPayload req -> routeTunnelPayload(req.tunnelId(), req.payload());
      case MatchmakingRequest.GameStarted req -> gameStartedNotify(req.gameSession());
      case MatchmakingRequest.GameQuit req -> gameQuitNotify(req.nick());
      case MatchmakingRequest.FreeQuitStop _ -> freeQuitStopNotify();
      case MatchmakingRequest.GameLost _ -> gameLostNotify();
      case MatchmakingRequest.GameWon _ -> gameWonNotify();
      case MatchmakingRequest.UpdateGameStatus req ->
          updateGameStatus(req.tick(), req.status().stream().mapToInt(Integer::intValue).toArray());
    }
  }

  void handleError(IOException e) {
    MatchmakingServer.getLogger().info(username + " logged out. Caused by: " + e.getMessage());
    MatchmakingServer.getLogger().throwing("Client", "handleError", e);
    close();
  }

  private void requestProfiles() {
    if (!guest) {
      send(
          new MatchmakingResponse.UpdateProfileList(
              Arrays.asList(DBInterface.getProfiles(username, revision)), DBInterface.getLastUsedProfile(username)));
    }
  }

  private void setProfile(String nick) {
    closeProfile();
    if (!guest) {
      updateProfile(nick);
    } else {
      updateProfile(new Profile(username, 0, 0, 0, 0, revision));
    }
    if (active_profile != null) {
      server.putActiveClient(active_profile.getNick(), this);
      DBInterface.profileOnline(active_profile.getNick());
      server.joinStandardChatRoom(this);
    }
  }

  private void createProfile(String nick) {
    if (!guest) {
      Profile[] profiles = DBInterface.getProfiles(username, revision);
      if (profiles.length >= DBInterface.getSettingsInt("max_profiles")) {
        send(new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_TOO_MANY));
        return;
      }
      try {
        Authenticator.checkUsername(nick);
      } catch (InvalidUsernameException e) {
        send(new MatchmakingResponse.CreateProfileError(e.getError()));
        return;
      }
      if (nick.toLowerCase(Locale.ROOT).startsWith("guest")) {
        send(new MatchmakingResponse.CreateProfileError(MatchmakingError.PROFILE_GUEST));
        return;
      }
      if (DBInterface.nickExists(nick)) {
        send(new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_ALREADY_EXISTS));
        return;
      }
      DBInterface.createProfile(username, nick);
      send(new MatchmakingResponse.CreateProfileSuccess());
    }
  }

  private void logPriority(String other_nick, int priority) {
    if (current_session != null && active_profile != null && server.getActiveClient(other_nick) != null) {
      DBInterface.logPriority(current_session.getDatabaseID(), active_profile.getNick(), other_nick, priority);
    }
  }

  private void deleteProfile(String nick) {
    if (!guest) {
      DBInterface.deleteProfile(username, nick);
    }
  }

  void updateProfile() {
    if (!guest && active_profile != null) {
      updateProfile(active_profile.getNick());
    }
  }

  private void updateProfile(String nick) {
    if (!guest) {
      Profile profile = DBInterface.getProfile(username, nick, revision);
      if (profile != null) {
        updateProfile(profile);
        DBInterface.setLastUsedProfile(username, nick);
      }
    }
  }

  private void updateProfile(Profile profile) {
    active_profile = profile;
    send(new MatchmakingResponse.UpdateProfile(active_profile));
  }

  @Nullable Profile getProfile() {
    return active_profile;
  }

  private void freeQuitStopNotify() {
    if (current_session != null) {
      current_session.freeQuitStop();
    }
  }

  private void updateGameStatus(int tick, int[] status) {
    if (current_session != null && tick >= 0) {
      current_session.updateGameStatus(tick, status);
    }
  }

  private void gameQuitNotify(String nick) {
    if (current_session == null) {
      return;
    }
    Client client = server.getActiveClient(nick);
    if (client == null) {
      return;
    }
    if (client == this) {
      current_session.gameQuit(server, this);
      setGameSession(null);
    } else {
      current_session.participantQuit(server, client);
    }
  }

  private void gameLostNotify() {
    if (current_session == null) {
      return;
    }
    current_session.gameLost(server, this);
    setGameSession(null);
  }

  private void gameWonNotify() {
    if (current_session == null) {
      return;
    }
    send(new MatchmakingResponse.GameWonAck());
    current_session.gameWon(server, this);
    setGameSession(null);
  }

  private void gameStartedNotify(GameSession game_session) {
    if (game_session.getParticipants().length == 0) {
      MatchmakingServer.getLogger().warning("Invalid GameSession received from " + getUsername());
      return;
    }
    Participant[] participants = game_session.getParticipants();
    int database_id = -1;
    for (int i = 0; i < participants.length; i++) {
      Client client = server.getClientFromID(participants[i].matchId());
      if (client == null) {
        MatchmakingServer.getLogger().warning("Invalid participant in GameSession from " + getUsername());
        break;
      }
      Profile p = client.getProfile();
      if (p == null || !p.getNick().equals(participants[i].nick())) {
        MatchmakingServer.getLogger()
            .warning(
                "Invalid nickparticipant in GameSession from "
                    + getUsername()
                    + " or "
                    + client.getUsername()
                    + " has given wrong nick");
        break;
      }
      if (i == 0 && client.getCurrentGameId() != -1) {
        database_id = client.getCurrentGameId();
      }
      TimestampedGameSession client_session = client.getGameSession();
      if (client_session != null && client_session.getSession().getID() == game_session.getID()) {
        if (!client_session.getSession().equals(game_session)) {
          MatchmakingServer.getLogger()
              .warning("GameSession from " + getUsername() + " does not match the one from " + client.getUsername());
          break;
        }
        if (!client_session.join(server, this)) {
          MatchmakingServer.getLogger()
              .warning(
                  getUsername()
                      + " joined session "
                      + Integer.toHexString(game_session.getID())
                      + " too late or seat already taken");
          break;
        }
        MatchmakingServer.getLogger()
            .info("GameSession " + Integer.toHexString(game_session.getID()) + " joined by " + getUsername());
        setGameSession(client_session);
        return;
      }
    }
    MatchmakingServer.getLogger()
        .info(
            "Game "
                + database_id
                + ": New GameSession "
                + Integer.toHexString(game_session.getID())
                + " started by "
                + getUsername());
    TimestampedGameSession new_session = new TimestampedGameSession(game_session, database_id);
    if (new_session.join(server, this)) {
      setGameSession(new_session);
      DBInterface.startGame(new_session, server);
    } else {
      MatchmakingServer.getLogger().warning("Game " + database_id + ": " + getUsername() + " could not join own game");
    }
  }

  private void setGameSession(@Nullable TimestampedGameSession t) {
    if (t != null && current_session != null) {
      gameLostNotify();
    }
    current_session = t;
    int database_id = t != null ? t.getDatabaseID() : -1;
    if (active_profile != null) {
      DBInterface.profileSetGame(active_profile.getNick(), database_id);
    }
    if (current_room != null) {
      current_room.sendUsers();
    }
  }

  private @Nullable TimestampedGameSession getGameSession() {
    return current_session;
  }

  boolean isPlaying() {
    return current_session != null;
  }

  String getUsername() {
    return username;
  }

  int getHostID() {
    return host_id;
  }

  private @Nullable Game getCurrentGame() {
    return current_game;
  }

  private int getCurrentGameId() {
    return current_game_id;
  }

  private int getRevision() {
    return revision;
  }

  private void requestList(MatchmakingListType listType, int updateKey) {
    if (updateKey != this.update_key) {
      send(new MatchmakingResponse.UpdateComplete(this.update_key));
      return;
    }
    send(new MatchmakingResponse.UpdateStart(listType));
    switch (listType) {
      case GAME -> {
        List<GameHost> chunk = new ArrayList<>(CHUNK_SIZE);
        for (Client client : server.getGameHosts()) {
          Game game = client.getCurrentGame();
          if (game != null) {
            try {
              chunk.add(new GameHost(GAME_CODEC.encodePayload(game), client.getHostID(), client.getRevision()));
            } catch (IOException e) {
              MatchmakingServer.getLogger().log(Level.WARNING, "Failed to encode game " + game.name(), e);
              continue;
            }
            if (chunk.size() == CHUNK_SIZE) {
              send(new MatchmakingResponse.UpdateGameList(chunk));
              chunk.clear();
            }
          }
        }
        if (!chunk.isEmpty()) {
          send(new MatchmakingResponse.UpdateGameList(chunk));
        }
      }
      case CHAT_ROOM_LIST -> {
        List<ChatRoomEntry> chunk = new ArrayList<>(CHUNK_SIZE);
        for (ChatRoom chatRoom : server.getChatRooms().values()) {
          chunk.add(new ChatRoomEntry(chatRoom.getName(), chatRoom.getUsers().size()));
          if (chunk.size() == CHUNK_SIZE) {
            send(new MatchmakingResponse.UpdateChatRoomList(chunk));
            chunk.clear();
          }
        }
        if (!chunk.isEmpty()) {
          send(new MatchmakingResponse.UpdateChatRoomList(chunk));
        }
      }
      case RANKING_LIST -> {
        RankingEntry[] all = DBInterface.getTopRankings(50);
        List<RankingEntry> chunk = new ArrayList<>(CHUNK_SIZE);
        for (RankingEntry entry : all) {
          chunk.add(entry);
          if (chunk.size() == CHUNK_SIZE) {
            send(new MatchmakingResponse.UpdateRankingList(chunk));
            chunk.clear();
          }
        }
        if (!chunk.isEmpty()) {
          send(new MatchmakingResponse.UpdateRankingList(chunk));
        }
      }
    }
    this.update_key = random.nextInt();
    send(new MatchmakingResponse.UpdateComplete(this.update_key));
  }

  private void closeTunnel(HostSequenceID addressTo) {
    Client client = tunnels.remove(addressTo);
    if (client != null) {
      client.tunnelClosed(addressTo);
    }
  }

  private void openTunnel(int addressTo, int seq) {
    HostSequenceID hostSeqId = new HostSequenceID(getHostID(), seq);
    Client client = server.getClientFromID(addressTo);
    Profile profile = active_profile;
    if (client != null && profile != null) {
      tunnels.put(hostSeqId, client);
      client.tunnelOpened(hostSeqId, remote_address, local_remote_address, profile, this);
    } else {
      send(new MatchmakingResponse.TunnelClosed(hostSeqId));
    }
  }

  private void tunnelClosed(HostSequenceID addressFrom) {
    if (tunnels.remove(addressFrom) != null) {
      send(new MatchmakingResponse.TunnelClosed(addressFrom));
    }
  }

  void close() {
    if (closed) {
      return;
    }
    closed = true;
    for (Map.Entry<HostSequenceID, Client> entry : List.copyOf(tunnels.entrySet())) {
      Client client = entry.getValue();
      if (client != this) {
        client.tunnelClosed(entry.getKey());
      }
    }
    tunnels.clear();
    channel.close();
    closeProfile();
    server.logoutClient(this);
  }

  private void closeProfile() {
    gameLostNotify();
    leaveRoom();
    unregisterGame();
    if (active_profile != null) {
      server.removeActiveClient(active_profile.getNick());
      DBInterface.profileOffline(active_profile.getNick());
      active_profile = null;
    }
  }

  private void tunnelOpened(
      HostSequenceID addressTo,
      InetAddress inetAddressTo,
      String localInetAddressTo,
      Profile profile,
      Client remoteClient) {
    tunnels.put(addressTo, remoteClient);
    send(new MatchmakingResponse.TunnelOpened(addressTo, inetAddressTo.getHostAddress(), localInetAddressTo, profile));
  }

  private void receiveTunnelPayload(HostSequenceID address, SerdePayload payload) {
    send(new MatchmakingResponse.ReceiveTunnelPayload(address, payload));
  }

  private void routeTunnelPayload(HostSequenceID addressTo, SerdePayload payload) {
    Client client = tunnels.get(addressTo);
    if (client != null) {
      client.receiveTunnelPayload(addressTo, payload);
    } else {
      tunnelClosed(addressTo);
    }
  }

  private void tunnelAccepted(HostSequenceID hostSeq) {
    send(new MatchmakingResponse.TunnelAccepted(hostSeq));
  }

  private void acceptTunnel(HostSequenceID addressTo) {
    Client client = tunnels.get(addressTo);
    if (client != null) {
      client.tunnelAccepted(addressTo);
    } else {
      tunnelClosed(addressTo);
    }
  }

  private void registerGame(SerdePayload payload) {
    Game game;
    try {
      game = GAME_CODEC.decodePayload(payload);
    } catch (IOException e) {
      MatchmakingServer.getLogger().log(Level.WARNING, "Rejected undecodable game from " + getUsername(), e);
      return;
    }
    if (active_profile != null) {
      current_game = game;
      server.registerGameHost(this);
      MatchmakingServer.getLogger().info("Game registered, name = " + current_game.name());
      current_game_id = DBInterface.createGame(game, active_profile.getNick());

      if (current_room != null) {
        String formattedMessage =
            active_profile.getNick() + " has created a game called \"" + current_game.name() + "\".";
        server.getChatLogger().info(formattedMessage);
        current_room.sendMessage("Server", formattedMessage);
      }
    }
  }

  private void unregisterGame() {
    if (server.unregisterGameHost(this)) {
      if (current_game != null) {
        MatchmakingServer.getLogger().info("Game unregistered, name = " + current_game.name());
      }
      current_game = null;
      current_game_id = -1;
      if (active_profile != null) {
        DBInterface.dropGame(active_profile.getNick());
      }
    }
  }

  void joinRoom(String room_name) {
    if (active_profile != null) {
      if (current_room == null && ChatRoom.isNameValid(room_name)) {
        ChatRoom room = server.getOrCreateChatRoom(room_name);
        if (room.join(this)) {
          MatchmakingServer.getLogger().info(active_profile.getNick() + " joined chat room, name = " + room.getName());
          current_room = room;
          send(new MatchmakingResponse.JoiningChatRoom(current_room.getName()));
          send(
              new MatchmakingResponse.ChatRoomMessage(
                  "Server",
                  "Welcome to the Tribal Trouble multiplayer server. Please keep a proper tone while playing online: All activity in the chatrooms and the game is logged and any abusive behavior will result in the immediate banning from the multiplayer server at Oddlabs' discretion."));
        } else {
          send(new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_TOO_MANY_USERS));
        }
      } else {
        send(new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_INVALID_NAME));
      }
    }
  }

  private void sendPrivateMessage(String nick, String msg) {
    if (active_profile != null) {
      if (guest) {
        send(new MatchmakingResponse.PrivateMessage("Server", "Sorry, only registered users are able to chat."));
        return;
      }
      Client client = server.getActiveClient(nick);
      if (client != null) {
        server.getChatLogger().info("To " + nick + ": " + formatChat(active_profile.getNick(), msg));
        client.send(new MatchmakingResponse.PrivateMessage(active_profile.getNick(), msg));
        if (client != this) {
          send(new MatchmakingResponse.PrivateMessage(active_profile.getNick(), msg));
        }
      } else {
        send(new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_NO_SUCH_NICK));
      }
    }
  }

  private void requestInfo(String nick) {
    Client client = server.getActiveClient(nick);
    if (client != null) {
      Profile profile = client.getProfile();
      if (profile != null) {
        send(new MatchmakingResponse.ReceiveInfo(profile));
      } else {
        send(new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_NO_SUCH_NICK));
      }
    } else {
      send(new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_NO_SUCH_NICK));
    }
  }

  private static String formatChat(String nick, String message) {
    return "<" + nick + "> " + message;
  }

  private void sendMessageToRoom(String msg) {
    if (current_room != null && active_profile != null) {
      if (guest) {
        send(new MatchmakingResponse.PrivateMessage("Server", "Sorry, only registered users are able to chat."));
        return;
      }
      String formattedMessage = formatChat(active_profile.getNick(), msg);
      server.getChatLogger().info(formattedMessage);
      current_room.sendMessage(active_profile.getNick(), msg);
    }
  }

  private void leaveRoom() {
    if (current_room != null) {
      current_room.leave(this);
      current_room = null;
    }
  }
}
