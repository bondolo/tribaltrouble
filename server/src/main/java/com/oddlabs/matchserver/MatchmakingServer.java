package com.oddlabs.matchserver;

import com.oddlabs.event.Deterministic;
import com.oddlabs.event.NotDeterministic;
import com.oddlabs.matchmaking.MatchmakingConstants;
import com.oddlabs.matchmaking.MatchmakingRequest;
import com.oddlabs.matchmaking.MatchmakingResponse;
import com.oddlabs.net.ConnectionListenerInterface;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SocketConnectionListener;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.jspecify.annotations.Nullable;

/// Server handling player matchmaking, chat rooms, and game coordination.
public final class MatchmakingServer implements ConnectionListenerInterface, AutoCloseable {
  private static final Logger logger = Logger.getLogger("com.oddlabs.matchserver");
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);

  private final Logger chat_logger = Logger.getLogger("chatlog");
  private final SocketConnectionListener connection_listener;
  private final DBInterface database;
  private final Map<String, Client> online_users = new HashMap<>();
  private final Map<Integer, Client> client_map = new HashMap<>();
  private final Set<Client> game_hosts = new HashSet<>();
  private final Map<String, Client> active_clients = new HashMap<>();
  private final Map<String, ChatRoom> chat_rooms = new HashMap<>();
  private final Set<MatchmakingSession> sessions = new LinkedHashSet<>();
  private int current_id = 1;
  private @Nullable IOException fatalError;
  private int guest_postfix = 1;
  private int current_random_seed = 1;

  public MatchmakingServer(NetworkSelector network, @Nullable InetAddress address, int port, DBInterface database) {
    this.connection_listener = new SocketConnectionListener(network, new InetSocketAddress(address, port), this);
    this.database = database;
  }

  private static void configureFileLoggers(Logger chatLogger) {
    try {
      Handler fh = new FileHandler("logs/matchserver.%g.log", 10 * 1024 * 1024, 50);
      fh.setFormatter(new SimpleFormatter());
      logger.addHandler(fh);
      logger.setLevel(Level.ALL);
      Handler chatFh = new FileHandler("logs/chatlog.%g.log", 10 * 1024 * 1024, 50);
      chatFh.setFormatter(new SimpleFormatter());
      chatLogger.addHandler(chatFh);
      chatLogger.setLevel(Level.ALL);
    } catch (Exception e) {
      logger.log(Level.SEVERE, "Failed to configure file logger", e);
    }
  }

  static Logger getLogger() {
    return logger;
  }

  Logger getChatLogger() {
    return chat_logger;
  }

  DBInterface getDatabase() {
    return database;
  }

  String nextGuestUsername() {
    return "Guest" + guest_postfix++;
  }

  int nextRandomSeed() {
    return current_random_seed++;
  }

  public int getPort() {
    return connection_listener.getPort();
  }

  @Override
  public void incomingConnection(SocketConnectionListener connection_listener, InetAddress remote_address) {
    int id = current_id++;
    this.connection_listener.acceptFramedConnection(
        RESPONSE_CODEC,
        REQUEST_CODEC,
        channel -> {
          MatchmakingSession session = new MatchmakingSession(this, channel, remote_address, id);
          sessions.add(session);
          return session;
        });
  }

  void removeSession(MatchmakingSession session) {
    sessions.remove(session);
  }

  Client loginClient(
      InetAddress remote_address,
      String username,
      MessageChannel<MatchmakingResponse, MatchmakingRequest> channel,
      boolean guest,
      int revision,
      int host_id)
      throws SQLException {
    Client old_logged_in = online_users.remove(username.toLowerCase(Locale.ROOT));
    if (old_logged_in != null) {
      old_logged_in.close();
      logger.info(username + " overtaked old login");
    }
    Client client = new Client(this, channel, username, guest, revision, host_id);
    online_users.put(username.toLowerCase(Locale.ROOT), client);
    client_map.put(client.getHostID(), client);
    logger.info(username + " logged in from " + remote_address.getHostAddress());
    return client;
  }

  @Nullable Client getClientFromID(int host_id) {
    return client_map.get(host_id);
  }

  @Override
  public void error(SocketConnectionListener conn_id, IOException e) {
    logger.log(Level.SEVERE, "Server socket failed", e);
    fatalError = e;
    try {
      close();
    } catch (SQLException closeError) {
      e.addSuppressed(closeError);
    }
  }

  void logoutClient(Client client) {
    online_users.remove(client.getUsername().toLowerCase(Locale.ROOT));
    removeInstance(client.getHostID());
  }

  void removeInstance(int instance_id) {
    client_map.remove(instance_id);
  }

  void registerGameHost(Client client) {
    game_hosts.add(client);
  }

  boolean unregisterGameHost(Client client) {
    return game_hosts.remove(client);
  }

  Set<Client> getGameHosts() {
    return game_hosts;
  }

  void putActiveClient(String nick, Client client) {
    active_clients.put(nick.toLowerCase(Locale.ROOT), client);
  }

  @Nullable Client getActiveClient(String nick) {
    return active_clients.get(nick.toLowerCase(Locale.ROOT));
  }

  void removeActiveClient(String nick) {
    active_clients.remove(nick.toLowerCase(Locale.ROOT));
  }

  Map<String, ChatRoom> getChatRooms() {
    return chat_rooms;
  }

  ChatRoom getOrCreateChatRoom(String roomName) {
    return chat_rooms.computeIfAbsent(roomName, name -> new ChatRoom(this, name));
  }

  void removeChatRoom(String roomName) {
    chat_rooms.remove(roomName);
  }

  void joinStandardChatRoom(Client client) {
    int roomPostfix = 0;
    while (true) {
      roomPostfix++;
      ChatRoom room = getOrCreateChatRoom("Chatroom" + roomPostfix);
      if (room.getUsers().size() > MatchmakingConstants.MAX_ROOM_USERS / 2) {
        continue;
      }
      client.joinRoom(room.getName());
      return;
    }
  }

  @Override
  public void close() throws SQLException {
    connection_listener.close();
    SQLException failure = null;
    for (MatchmakingSession session : List.copyOf(sessions)) {
      try {
        session.close();
      } catch (SQLException e) {
        if (failure == null) {
          failure = e;
        } else {
          failure.addSuppressed(e);
        }
      }
    }
    sessions.clear();
    online_users.clear();
    client_map.clear();
    game_hosts.clear();
    active_clients.clear();
    chat_rooms.clear();
    if (failure != null) {
      throw failure;
    }
  }

  private static void postPanic() {
    try (DBUtils database = DBUtils.connect(DBUtils.DEFAULT_SQLITE_URL, null, null)) {
      database.postSystemMessage("elias, xar, jacob, thufir: Matchmaking service crashed!");
    } catch (Throwable t) {
      logger.throwing("MatchmakingServer", "postPanic", t);
    }
  }

  public static void main(String[] args) {
    try {
      Deterministic deterministic = new NotDeterministic();
      try (DBUtils dbUtils = DBUtils.connect(DBUtils.DEFAULT_SQLITE_URL, null, null);
          NetworkSelector network = new NetworkSelector(deterministic);
          MatchmakingServer server =
              new MatchmakingServer(
                  network, null, MatchmakingConstants.MATCHMAKING_SERVER_PORT, new DBInterface(dbUtils))) {
        configureFileLoggers(server.getChatLogger());
        server.getDatabase().initDropGames();
        server.getDatabase().clearOnlineProfiles();
        logger.info("Matchmaking server started.");
        while (server.fatalError == null) {
          network.tickBlocking();
        }
        throw server.fatalError;
      }
    } catch (Throwable t) {
      logger.throwing("MatchmakingServer", "main", t);
      postPanic();
      System.exit(1);
    }
  }
}
