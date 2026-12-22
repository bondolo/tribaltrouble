package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingConstants;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.wire.MatchmakingRequest;
import com.oddlabs.matchmaking.wire.MatchmakingResponse;
import com.oddlabs.net.FramedConnection;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.util.Utils;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.SequencedCollection;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Client endpoint for interacting with the matchmaking and chat server.
public final class MatchmakingClient implements AutoCloseable {
  private static final ResourceBundle bundle = ResourceBundle.getBundle(MatchmakingClient.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  private static final Logger logger = Logger.getLogger(MatchmakingClient.class.getName());
  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<Game> GAME_CODEC = new SerdeMessageCodec<>(Game.class);

  private enum State {
    NOT_CONNECTED,
    AWAITING_OK,
    LOGGED_IN
  }

  private final Network network;
  private final InetSocketAddress matchmaking_address;
  private final Map<HostSequenceID, TunnelledConnection<?, ?>> tunnels = new HashMap<>();
  private final EnumSet<MatchmakingListType> update_requested_types = EnumSet.noneOf(MatchmakingListType.class);
  private final ChatHistory chat_room_history =
      new ChatHistory() {
        @Override
        public void chat(ChatMessage message) {
          if (message.type() == ChatMessage.Type.PRIVATE || message.type() == ChatMessage.Type.CHATROOM) {
            addMessage(message.formatLong());
          }
        }
      };
  private @Nullable MatchmakingUiListener ui_listener;
  private boolean waitingForGameWonAck;
  private int current_seq_id = 1;
  private final ChannelHandler channelHandler = new ChannelHandler();
  private @Nullable MessageChannel<MatchmakingRequest, MatchmakingResponse> channel;
  private @Nullable TunnelledConnectionListener tunnelled_listener;
  private @Nullable Integer host_id;
  private String username = i18n("player");
  private @Nullable Profile active_profile = null;
  private State state = State.NOT_CONNECTED;
  private boolean update_allowed;
  private int update_key = 0;
  private @Nullable ProfileListener create_profile_listener;
  private @Nullable ChatRoomInfo chat_room_info;
  private @Nullable List<ChatRoomUser> pending_chat_room_users;

  private @Nullable Login login;
  private @Nullable LoginDetails login_details;

  public MatchmakingClient(Network network) {
    this(
        network, new InetSocketAddress(InetAddress.getLoopbackAddress(), MatchmakingConstants.MATCHMAKING_SERVER_PORT));
  }

  MatchmakingClient(Network network, InetSocketAddress matchmaking_address) {
    this.network = network;
    this.matchmaking_address = matchmaking_address;
    network.getChatHub().addListener(chat_room_history);
  }

  MatchmakingClient(Network network, MessageChannel<MatchmakingRequest, MatchmakingResponse> channel) {
    this(network);
    this.channel = channel;
    this.state = State.LOGGED_IN;
  }

  public SequencedCollection<String> getChatRoomHistory() {
    return chat_room_history.getMessages();
  }

  private void sendRequest(MatchmakingRequest request) {
    MessageChannel<MatchmakingRequest, MatchmakingResponse> current_channel = channel;
    if (current_channel != null && current_channel.isConnected()) {
      current_channel.send(request);
    }
  }

  public void requestProfiles() {
    sendRequest(new MatchmakingRequest.RequestProfiles());
  }

  public void requestList(MatchmakingListType listType) {
    if (update_allowed) {
      update_allowed = false;
      sendRequest(new MatchmakingRequest.RequestList(listType, update_key));
    } else {
      update_requested_types.add(listType);
    }
  }

  public @Nullable Profile getProfile() {
    return active_profile;
  }

  public void setProfile(String nick) {
    sendRequest(new MatchmakingRequest.SetProfile(nick));
  }

  public void setCreatingProfileListener(ProfileListener listener) {
    create_profile_listener = listener;
  }

  public void createProfile(String nick) {
    sendRequest(new MatchmakingRequest.CreateProfile(nick));
  }

  public void deleteProfile(String nick) {
    sendRequest(new MatchmakingRequest.DeleteProfile(nick));
  }

  public void logPriority(String nick, int priority) {
    sendRequest(new MatchmakingRequest.LogPriority(nick, priority));
  }

  private static List<HostedGame> decodeGames(List<GameHost> hosts) {
    List<HostedGame> games = new ArrayList<>(hosts.size());
    for (GameHost host : hosts) {
      try {
        games.add(new HostedGame(GAME_CODEC.decodePayload(host.game()), host.hostId(), host.revision()));
      } catch (IOException e) {
        logger.log(Level.WARNING, "Ignoring undecodable hosted game " + host.hostId(), e);
      }
    }
    return games;
  }

  public void registerGame(Game game) {
    if (isConnected()) {
      try {
        sendRequest(new MatchmakingRequest.RegisterGame(GAME_CODEC.encodePayload(game)));
      } catch (IOException e) {
        logger.log(Level.WARNING, "Failed to encode game for registration", e);
      }
    }
  }

  public void unregisterGame() {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.UnregisterGame());
    }
  }

  public void sendMessageToRoom(String message) {
    sendRequest(new MatchmakingRequest.SendRoomMessage(message));
  }

  public void notifyGameStarted(GameSession gameSession) {
    waitingForGameWonAck = false;
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.GameStarted(gameSession));
    }
  }

  public void notifyGameWon() {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.GameWon());
      waitingForGameWonAck = true;
    }
  }

  void notifyFreeQuitStop() {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.FreeQuitStop());
    }
  }

  void updateGameStatus(int tick, int[] status) {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.UpdateGameStatus(tick, Arrays.stream(status).boxed().toList()));
    }
  }

  void notifyGameQuit(String playerName) {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.GameQuit(playerName));
    }
  }

  void notifyGameLost() {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.GameLost());
    }
  }

  public boolean isWaitingForGameWonAck() {
    return waitingForGameWonAck;
  }

  public void setUiListener(@Nullable MatchmakingUiListener ui_listener) {
    this.ui_listener = ui_listener;
  }

  public void sendPrivateMessage(String nick, String message) {
    sendRequest(new MatchmakingRequest.SendPrivateMessage(nick, message));
  }

  public void joinRoom(String name) {
    sendRequest(new MatchmakingRequest.JoinRoom(name));
  }

  public void requestInfo(String nick) {
    sendRequest(new MatchmakingRequest.RequestInfo(nick));
  }

  public void leaveChatRoom() {
    if (isConnected()) {
      sendRequest(new MatchmakingRequest.LeaveRoom());
    }
    chat_room_info = null;
    pending_chat_room_users = null;
  }

  public @Nullable ChatRoomInfo getChatRoomInfo() {
    return chat_room_info;
  }

  public boolean isConnected() {
    return state == State.LOGGED_IN;
  }

  public void login(NetworkSelector network, @Nullable Login login, @Nullable LoginDetails login_details) {
    close();
    this.login = login;
    this.login_details = login_details;
    state = State.AWAITING_OK;
    channel = new FramedConnection<>(network, matchmaking_address, REQUEST_CODEC, RESPONSE_CODEC, channelHandler);
  }

  public @Nullable Integer getHostId() {
    return host_id;
  }

  public String getUsername() {
    return username;
  }

  void registerTunnel(HostSequenceID host_seq, TunnelledConnection<?, ?> tunnel) {
    Object old = tunnels.put(host_seq, tunnel);
    assert old == null;
  }

  HostSequenceID registerTunnel(int address, TunnelledConnection<?, ?> tunnel) {
    Integer localHostId = host_id;
    if (localHostId == null) {
      throw new IllegalStateException("Matchmaking client is not logged in");
    }
    int seq_id = current_seq_id++;
    HostSequenceID host_seq = new HostSequenceID(localHostId, seq_id);
    sendRequest(new MatchmakingRequest.OpenTunnel(address, seq_id));
    registerTunnel(host_seq, tunnel);
    return host_seq;
  }

  void unregisterTunnel(HostSequenceID host_seq, TunnelledConnection<?, ?> tunnel) {
    if (isConnected()) {
      Object old = tunnels.remove(host_seq);
      assert tunnel == old;
      closeTunnel(host_seq);
    }
  }

  void acceptTunnel(HostSequenceID hostSeq) {
    sendRequest(new MatchmakingRequest.AcceptTunnel(hostSeq));
  }

  void sendTunnelPayload(HostSequenceID address, SerdePayload payload) {
    sendRequest(new MatchmakingRequest.RouteTunnelPayload(address, payload));
  }

  public void closeTunnel(HostSequenceID host_seq) {
    sendRequest(new MatchmakingRequest.CloseTunnel(host_seq));
  }

  void registerTunnelledListener(TunnelledConnectionListener listener) {
    assert tunnelled_listener == null;
    this.tunnelled_listener = listener;
  }

  void unregisterTunnelledListener(TunnelledConnectionListener listener) {
    assert tunnelled_listener == listener;
    tunnelled_listener = null;
  }

  private @Nullable TunnelledConnection<?, ?> removeTunnel(HostSequenceID from) {
    return tunnels.remove(from);
  }

  private @Nullable TunnelledConnection<?, ?> getTunnel(HostSequenceID from) {
    return tunnels.get(from);
  }

  private void connected(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel) {
    int revision = AppConfig.REVISION;
    if (login != null && login_details != null) {
      channel.send(new MatchmakingRequest.CreateUser(login, login_details, revision));
    } else if (login != null) {
      channel.send(new MatchmakingRequest.LoginRequest(login, revision));
    } else {
      channel.send(new MatchmakingRequest.LoginAsGuest(revision));
    }
  }

  void handle(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel, MatchmakingResponse response) {
    switch (response) {
      case MatchmakingResponse.LoginOk loginOk -> {
        if (state == State.AWAITING_OK) {
          username = loginOk.username();
          host_id = loginOk.hostId();
          update_allowed = true;
          state = State.LOGGED_IN;
          MatchmakingListener listener = network.getMatchmakingListener();
          if (listener != null) {
            listener.loggedIn();
          }
        }
      }
      case MatchmakingResponse.LoginError loginError -> {
        close();
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.loginError(loginError.error());
        }
      }
      case MatchmakingResponse.UnsupportedProtocolVersion _ -> {
        close();
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.loginError(MatchmakingError.USER_VERSION_TOO_OLD);
        }
      }
      case MatchmakingResponse.UpdateProfileList profiles -> {
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.receivedProfiles(profiles.profiles(), profiles.lastProfileNick());
        }
      }
      case MatchmakingResponse.UpdateProfile profile -> active_profile = profile.profile();
      case MatchmakingResponse.CreateProfileSuccess _ -> {
        if (create_profile_listener != null) {
          create_profile_listener.success();
          create_profile_listener = null;
        }
      }
      case MatchmakingResponse.CreateProfileError profileError -> {
        if (create_profile_listener != null) {
          create_profile_listener.error(profileError.error());
          create_profile_listener = null;
        }
      }
      case MatchmakingResponse.JoiningChatRoom joiningChatRoom -> {
        assert chat_room_info == null;
        List<ChatRoomUser> pendingChatRoomUsers = pending_chat_room_users;
        pending_chat_room_users = null;
        ChatRoomUser[] users = pendingChatRoomUsers == null ? null : pendingChatRoomUsers.toArray(ChatRoomUser[]::new);
        chat_room_info = new ChatRoomInfo(joiningChatRoom.roomName(), users);
        chat_room_history.clear();
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.joinedChat(chat_room_info);
          if (pendingChatRoomUsers != null) {
            listener.updateChatRoom(chat_room_info);
          }
        }
      }
      case MatchmakingResponse.ChatRoomUsers chatRoomUsers -> {
        if (chat_room_info != null) {
          chat_room_info = new ChatRoomInfo(chat_room_info.name(), chatRoomUsers.users().toArray(ChatRoomUser[]::new));
          MatchmakingListener listener = network.getMatchmakingListener();
          if (listener != null) {
            listener.updateChatRoom(chat_room_info);
          }
        } else {
          pending_chat_room_users = chatRoomUsers.users();
        }
      }
      case MatchmakingResponse.ChatRoomMessage chatRoomMessage ->
          network
              .getChatHub()
              .chat(new ChatMessage(chatRoomMessage.nick(), chatRoomMessage.message(), ChatMessage.Type.CHATROOM));
      case MatchmakingResponse.PrivateMessage privateMessage ->
          network
              .getChatHub()
              .chat(new ChatMessage(privateMessage.nick(), privateMessage.message(), ChatMessage.Type.PRIVATE));
      case MatchmakingResponse.ReceiveInfo info -> {
        if (ui_listener != null) {
          ui_listener.onProfileReceived(info.profile().toString());
        }
      }
      case MatchmakingResponse.ErrorResponse error -> {
        if (ui_listener != null) {
          ui_listener.onErrorReceived(error.error());
        }
      }
      case MatchmakingResponse.UpdateStart updateStart -> {
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.clearList(updateStart.listType());
        }
      }
      case MatchmakingResponse.UpdateGameList games -> {
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.receivedGameList(decodeGames(games.games()));
        }
      }
      case MatchmakingResponse.UpdateChatRoomList chatRooms -> {
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.receivedChatRoomList(chatRooms.chatRooms());
        }
      }
      case MatchmakingResponse.UpdateRankingList rankings -> {
        MatchmakingListener listener = network.getMatchmakingListener();
        if (listener != null) {
          listener.receivedRankingList(rankings.rankings());
        }
      }
      case MatchmakingResponse.UpdateComplete updateComplete -> {
        update_key = updateComplete.nextUpdateKey();
        update_allowed = true;
        if (!update_requested_types.isEmpty()) {
          MatchmakingListType listType = update_requested_types.iterator().next();
          update_requested_types.remove(listType);
          requestList(listType);
        }
      }
      case MatchmakingResponse.GameWonAck _ -> waitingForGameWonAck = false;
      case MatchmakingResponse.TunnelOpened tunnelOpened -> {
        if (tunnelled_listener != null) {
          tunnelled_listener.requestTunnelledConnection(tunnelOpened.from(), tunnelOpened.profile());
        } else {
          closeTunnel(tunnelOpened.from());
        }
      }
      case MatchmakingResponse.TunnelClosed tunnelClosed -> {
        TunnelledConnection<?, ?> tunnel = removeTunnel(tunnelClosed.from());
        if (tunnel != null) {
          tunnel.tunnelClosed();
        }
      }
      case MatchmakingResponse.TunnelAccepted tunnelAccepted -> {
        TunnelledConnection<?, ?> tunnel = getTunnel(tunnelAccepted.from());
        if (tunnel != null) {
          tunnel.notifyConnected();
        } else {
          closeTunnel(tunnelAccepted.from());
        }
      }
      case MatchmakingResponse.ReceiveTunnelPayload tunnelPayload -> {
        TunnelledConnection<?, ?> tunnel = getTunnel(tunnelPayload.from());
        if (tunnel != null) {
          tunnel.receivePayload(tunnelPayload.payload());
        } else {
          closeTunnel(tunnelPayload.from());
        }
      }
    }
  }

  void error(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel, IOException e) {
    if (isStaleChannel(channel)) {
      return;
    }
    handleDisconnect();
  }

  void closed(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel) {
    if (isStaleChannel(channel)) {
      return;
    }
    handleDisconnect();
  }

  private final class ChannelHandler implements MessageChannelHandler<MatchmakingRequest, MatchmakingResponse> {
    @Override
    public void connected(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel) {
      MatchmakingClient.this.connected(channel);
    }

    @Override
    public void handle(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel, MatchmakingResponse response) {
      MatchmakingClient.this.handle(channel, response);
    }

    @Override
    public void error(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel, IOException e) {
      MatchmakingClient.this.error(channel, e);
    }

    @Override
    public void closed(MessageChannel<MatchmakingRequest, MatchmakingResponse> channel) {
      MatchmakingClient.this.closed(channel);
    }
  }

  private boolean isStaleChannel(MessageChannel<MatchmakingRequest, MatchmakingResponse> callbackChannel) {
    return state == State.NOT_CONNECTED || (this.channel != null && this.channel != callbackChannel);
  }

  private void handleDisconnect() {
    close();
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) {
      listener.connectionLost();
    }
  }

  @Override
  public void close() {
    if (tunnelled_listener != null) {
      tunnelled_listener.connectionClosed();
      tunnelled_listener = null;
    }
    for (TunnelledConnection<?, ?> tunnel : tunnels.values()) {
      tunnel.tunnelClosed();
    }
    tunnels.clear();
    if (channel != null) {
      channel.close();
      channel = null;
    }
    state = State.NOT_CONNECTED;
    waitingForGameWonAck = false;
    active_profile = null;
    chat_room_info = null;
    pending_chat_room_users = null;
  }
}
