package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingClientInterface;
import com.oddlabs.matchmaking.MatchmakingServerInterface;
import com.oddlabs.matchmaking.MatchmakingServerLoginInterface;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.TunnelAddress;
import com.oddlabs.net.ARMIEvent;
import com.oddlabs.net.ARMIInterfaceMethods;
import com.oddlabs.net.AbstractConnection;
import com.oddlabs.net.Connection;
import com.oddlabs.net.ConnectionInterface;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.IllegalARMIEventException;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SecureConnection;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.util.Utils;
import java.io.IOException;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.SequencedCollection;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Client endpoint for interacting with the matchmaking and chat server.
public final class MatchmakingClient implements MatchmakingClientInterface, ConnectionInterface, AutoCloseable {
  private static final ResourceBundle bundle = ResourceBundle.getBundle(MatchmakingClient.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  private static final String MATCHMAKING_HOST = "127.0.0.1";

  private static final int STATE_NOT_CONNECTED = 1;
  private static final int STATE_AWAITING_OK = 2;
  private static final int STATE_LOGGED_IN = 4;

  private final Network network;
  private final Map<HostSequenceID, TunnelledConnection<?, ?>> tunnels = new HashMap<>();
  private final ARMIInterfaceMethods interface_methods = new ARMIInterfaceMethods(MatchmakingClientInterface.class);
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
  private @Nullable SecureConnection conn;
  private @Nullable MatchmakingServerInterface matchmaking_interface;
  private @Nullable MatchmakingServerLoginInterface matchmaking_login_interface;
  private @Nullable TunnelledConnectionListener tunnelled_listener;
  private @Nullable TunnelAddress local_address;
  private String username = i18n("player");
  private @Nullable Profile active_profile = null;
  private int state = STATE_NOT_CONNECTED;
  private boolean update_allowed;
  private final Set<Integer> update_requested_types = new LinkedHashSet<>();
  private int update_key = 0;
  private @Nullable ProfileListener create_profile_listener;
  private @Nullable ChatRoomInfo chat_room_info;

  private @Nullable Login login;
  private @Nullable LoginDetails login_details;

  public MatchmakingClient(Network network) {
    this.network = network;
    network.getChatHub().addListener(chat_room_history);
  }

  MatchmakingClient(Network network, MatchmakingServerInterface connectedInterface) {
    this(network);
    this.matchmaking_interface = connectedInterface;
    this.state = STATE_LOGGED_IN;
  }

  public SequencedCollection<String> getChatRoomHistory() {
    return chat_room_history.getMessages();
  }

  @Override
  public void writeBufferDrained(AbstractConnection conn) {}

  @Override
  public void loginOK(String username, TunnelAddress address) {
    if (state == STATE_AWAITING_OK) {
      this.update_allowed = true;
      this.username = username;
      this.local_address = address;
      this.matchmaking_login_interface = null;
      this.matchmaking_interface =
          (MatchmakingServerInterface)
              ARMIEvent.createProxy(conn.getWrappedConnectionAndShutdown(), MatchmakingServerInterface.class);
      state = STATE_LOGGED_IN;
      MatchmakingListener listener = network.getMatchmakingListener();
      if (listener != null) {
        listener.loggedIn();
      }
    }
  }

  public void requestProfiles() {
    matchmaking_interface.requestProfiles();
  }

  public void requestList(int type) {
    if (update_allowed) {
      update_allowed = false;
      matchmaking_interface.requestList(type, update_key);
    } else update_requested_types.add(type);
  }

  public @Nullable Profile getProfile() {
    return active_profile;
  }

  /*	public final String getNick() {
          if (active_profile == null)
              return username;
          else
              return active_profile.getNick();
      }
  */
  public void setProfile(String nick) {
    matchmaking_interface.setProfile(nick);
  }

  @Override
  public void updateProfile(Profile profile) {
    active_profile = profile;
  }

  public void setCreatingProfileListener(ProfileListener listener) {
    create_profile_listener = listener;
  }

  @Override
  public void createProfileSuccess() {
    if (create_profile_listener != null) {
      create_profile_listener.success();
      create_profile_listener = null;
    }
  }

  @Override
  public void createProfileError(int error_code) {
    if (create_profile_listener != null) {
      create_profile_listener.error(error_code);
      create_profile_listener = null;
    }
  }

  public void createProfile(String nick) {
    matchmaking_interface.createProfile(nick);
  }

  public void deleteProfile(String nick) {
    matchmaking_interface.deleteProfile(nick);
  }

  public void logPriority(String nick, int priority) {
    matchmaking_interface.logPriority(nick, priority);
  }

  public void notifyGameStarted(GameSession gameSession) {
    waitingForGameWonAck = false;
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.gameStartedNotify(gameSession);
    }
  }

  public void notifyGameWon() {
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.gameWonNotify();
      waitingForGameWonAck = true;
    }
  }

  void notifyFreeQuitStop() {
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.freeQuitStopNotify();
    }
  }

  void updateGameStatus(int tick, int[] status) {
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.updateGameStatus(tick, status);
    }
  }

  void notifyGameQuit(String playerName) {
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.gameQuitNotify(playerName);
    }
  }

  void notifyGameLost() {
    if (isConnected() && matchmaking_interface != null) {
      matchmaking_interface.gameLostNotify();
    }
  }

  public boolean isWaitingForGameWonAck() {
    return waitingForGameWonAck;
  }

  @Override
  public void gameWonAck() {
    waitingForGameWonAck = false;
  }

  @Override
  public void updateStart(int type) {
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) {
      listener.clearList(type);
    }
  }

  @Override
  public void updateList(int type, /*GameHost[]*/ Object[] names) {
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) listener.receivedList(type, names);
  }

  @Override
  public void updateComplete(int next_update_key) {
    this.update_key = next_update_key;
    update_allowed = true;
    if (!update_requested_types.isEmpty()) {
      Iterator<Integer> it = update_requested_types.iterator();
      int type = it.next();
      it.remove();
      requestList(type);
    }
  }

  @Override
  public void updateProfileList(Profile[] profiles, String last_profile_nick) {
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) listener.receivedProfiles(profiles, last_profile_nick);
  }

  @Override
  public void joiningChatRoom(String room_name) {
    assert chat_room_info == null;
    chat_room_info = new ChatRoomInfo(room_name, null);

    chat_room_history.clear();
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) listener.joinedChat(chat_room_info);
  }

  @Override
  public void receiveChatRoomUsers(ChatRoomUser[] users) {
    if (chat_room_info != null) {
      chat_room_info = new ChatRoomInfo(chat_room_info.name(), users);

      MatchmakingListener listener = network.getMatchmakingListener();
      if (listener != null) listener.updateChatRoom(chat_room_info);
    }
  }

  @Override
  public void receiveChatRoomMessage(String owner, String msg) {
    network.getChatHub().chat(new ChatMessage(owner, msg, ChatMessage.Type.CHATROOM));
  }

  public void setUiListener(@Nullable MatchmakingUiListener ui_listener) {
    this.ui_listener = ui_listener;
  }

  @Override
  public void receivePrivateMessage(String nick, String msg) {
    network.getChatHub().chat(new ChatMessage(nick, msg, ChatMessage.Type.PRIVATE));
  }

  public void sendPrivateMessage(String nick, String message) {
    getInterface().sendPrivateMessage(nick, message);
  }

  public void joinRoom(String name) {
    getInterface().joinRoom(name);
  }

  public void requestInfo(String nick) {
    getInterface().requestInfo(nick);
  }

  @Override
  public void receiveInfo(Profile profile) {
    if (ui_listener != null) {
      ui_listener.onProfileReceived(profile.toString());
    }
  }

  public void leaveChatRoom() {
    if (isConnected()) getInterface().leaveRoom();
    chat_room_info = null;
  }

  public @Nullable ChatRoomInfo getChatRoomInfo() {
    return chat_room_info;
  }

  @Override
  public void error(int error_code) {
    if (ui_listener != null) {
      ui_listener.onErrorReceived(error_code);
    }
  }

  public boolean isConnected() {
    return state == STATE_LOGGED_IN;
  }

  private void open(NetworkSelector network) {
    close();

    this.conn =
        new SecureConnection(
            network.getDeterministic(),
            new Connection(network, MATCHMAKING_HOST, MatchmakingServerInterface.MATCHMAKING_SERVER_PORT, this),
            null);
    this.matchmaking_login_interface =
        (MatchmakingServerLoginInterface) ARMIEvent.createProxy(conn, MatchmakingServerLoginInterface.class);
  }

  public void login(NetworkSelector network, Login login, LoginDetails login_details) {
    this.login = login;
    this.login_details = login_details;
    open(network);
    state = STATE_AWAITING_OK;
  }

  @Override
  public void loginError(int error_code) {
    close();
    MatchmakingListener listener = network.getMatchmakingListener();
    if (listener != null) listener.loginError(error_code);
  }

  public @Nullable MatchmakingServerLoginInterface getLoginInterface() {
    assert !isConnected();
    return matchmaking_login_interface;
  }

  public @Nullable MatchmakingServerInterface getInterface() {
    assert isConnected();
    return matchmaking_interface;
  }

  public TunnelAddress getLocalAddress() {
    return local_address;
  }

  public String getUsername() {
    return username;
  }

  public void registerTunnel(HostSequenceID host_seq, TunnelledConnection<?, ?> conn) {
    Object old = tunnels.put(host_seq, conn);
    assert old == null;
  }

  public HostSequenceID registerTunnel(int address, TunnelledConnection<?, ?> conn) {
    int seq_id = current_seq_id++;
    HostSequenceID host_seq = new HostSequenceID(local_address.getHostID(), seq_id);
    matchmaking_interface.openTunnel(address, seq_id);
    registerTunnel(host_seq, conn);
    return host_seq;
  }

  public void unregisterTunnel(HostSequenceID host_seq, TunnelledConnection<?, ?> conn) {
    if (isConnected()) {
      Object old = tunnels.remove(host_seq);
      assert conn == old;
      closeTunnel(host_seq);
    }
  }

  void acceptTunnel(HostSequenceID host_seq) {
    matchmaking_interface.acceptTunnel(host_seq);
  }

  void routeTunnelEvent(HostSequenceID host_seq, ARMIEvent event) {
    matchmaking_interface.routeEvent(host_seq, event);
  }

  public void closeTunnel(HostSequenceID host_seq) {
    matchmaking_interface.closeTunnel(host_seq);
  }

  public void registerTunnelledListener(TunnelledConnectionListener listener) {
    assert tunnelled_listener == null;
    this.tunnelled_listener = listener;
  }

  public void unregisterTunnelledListener(TunnelledConnectionListener listener) {
    assert tunnelled_listener == listener;
    tunnelled_listener = null;
  }

  private TunnelledConnection<?, ?> removeTunnel(HostSequenceID from) {
    return tunnels.remove(from);
  }

  private TunnelledConnection<?, ?> getTunnel(HostSequenceID from) {
    return tunnels.get(from);
  }

  @Override
  public void tunnelClosed(HostSequenceID from) {
    TunnelledConnection<?, ?> tunnel = removeTunnel(from);
    if (tunnel != null) tunnel.tunnelClosed();
  }

  @Override
  public void tunnelAccepted(HostSequenceID from) {
    TunnelledConnection<?, ?> tunnel = getTunnel(from);
    if (tunnel != null) tunnel.connected();
    else closeTunnel(from);
  }

  @Override
  public void tunnelOpened(HostSequenceID from, InetAddress inet_from, InetAddress local_inet_from, Profile other) {
    if (tunnelled_listener != null) {
      tunnelled_listener.requestTunnelledConnection(from, inet_from, local_inet_from, other);
    } else closeTunnel(from);
  }

  @Override
  public void receiveRoutedEvent(HostSequenceID from, ARMIEvent event) {
    TunnelledConnection<?, ?> tunnel = getTunnel(from);
    if (tunnel != null) tunnel.receiveEvent(event);
    else closeTunnel(from);
  }

  @Override
  public void handle(Object sender, ARMIEvent event) {
    try {
      event.execute(interface_methods, this);
    } catch (IllegalARMIEventException e) {
      handleError(e);
    }
  }

  private void handleError(Exception e) {
    ErrorListener listener = network.getMatchmakingListener();
    close();
    if (listener != null) listener.connectionLost();
  }

  @Override
  public void connected(AbstractConnection connection) {
    Connection wrapped_connection = (Connection) conn.getWrappedConnection();
    matchmaking_login_interface.setLocalRemoteAddress(wrapped_connection.getLocalAddress());
    IO.println("wrapped_connection.getLocalAddress()	 = " + wrapped_connection.getLocalAddress());
    int revision = AppConfig.REVISION;
    if (login_details != null) matchmaking_login_interface.createUser(login, login_details, null, revision);
    else matchmaking_login_interface.login(login, null, revision);
  }

  @Override
  public void error(AbstractConnection conn, IOException e) {
    handleError(e);
  }

  @Override
  public void close() {
    // if (state == STATE_NOT_CONNECTED)
    //	return;
    if (tunnelled_listener != null) {
      tunnelled_listener.connectionClosed();
      tunnelled_listener = null;
    }
    for (TunnelledConnection<?, ?> tunnel : tunnels.values()) {
      tunnel.tunnelClosed();
    }
    tunnels.clear();
    if (conn != null) {
      conn.close();
      conn = null;
    }
    state = STATE_NOT_CONNECTED;
    waitingForGameWonAck = false;
    matchmaking_interface = null;
    active_profile = null;
  }
}
