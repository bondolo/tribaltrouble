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
import com.oddlabs.net.TaskThread;
import com.oddlabs.net.TlsConfig;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.jspecify.annotations.Nullable;

/// Server handling player matchmaking, chat rooms, and game coordination.
public final class MatchmakingServer implements ConnectionListenerInterface, AutoCloseable {
  static final int DEFAULT_MAX_PRE_AUTH_SESSIONS = 128;
  static final int DEFAULT_MAX_PRE_AUTH_PER_IP = 16;

  private static final long WARNING_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
  private static final String MAX_PRE_AUTH_SESSIONS_PROPERTY = "tribaltrouble.matchserver.maxPreAuthSessions";
  private static final String MAX_PRE_AUTH_PER_IP_PROPERTY = "tribaltrouble.matchserver.maxPreAuthPerIp";
  private static final Logger logger = Logger.getLogger("com.oddlabs.matchserver");
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);

  private final NetworkSelector network;
  private final Logger chat_logger = Logger.getLogger("chatlog");
  private final SocketConnectionListener connection_listener;
  private final DBInterface database;
  private final int maxPreAuthSessions;
  private final int maxPreAuthPerIp;
  private final Map<String, Client> online_users = new HashMap<>();
  private final Map<Integer, Client> client_map = new HashMap<>();
  private final Set<Client> game_hosts = new HashSet<>();
  private final Map<String, Client> active_clients = new HashMap<>();
  private final Map<String, ChatRoom> chat_rooms = new HashMap<>();
  private final Set<MatchmakingSession> sessions = new LinkedHashSet<>();
  private final Map<InetAddress, Integer> preAuthByIp = new HashMap<>();
  private final AtomicLong lastAuthOverloadWarningNanos = new AtomicLong(Long.MIN_VALUE);
  private final AtomicLong lastPreAuthLimitWarningNanos = new AtomicLong(Long.MIN_VALUE);
  private int current_id = 1;
  private int preAuthCount;
  private @Nullable IOException fatalError;
  private int guest_postfix = 1;
  private int current_random_seed = 1;

  public MatchmakingServer(NetworkSelector network, @Nullable InetAddress address, int port, DBInterface database) {
    this(network, address, port, database, DEFAULT_MAX_PRE_AUTH_SESSIONS, DEFAULT_MAX_PRE_AUTH_PER_IP);
  }

  MatchmakingServer(
      NetworkSelector network,
      @Nullable InetAddress address,
      int port,
      DBInterface database,
      int maxPreAuthSessions,
      int maxPreAuthPerIp) {
    if (maxPreAuthSessions < 1 || maxPreAuthPerIp < 1) {
      throw new IllegalArgumentException("Pre-authentication session limits must be positive");
    }
    this.network = network;
    this.database = database;
    this.maxPreAuthSessions = maxPreAuthSessions;
    this.maxPreAuthPerIp = maxPreAuthPerIp;
    this.connection_listener = new SocketConnectionListener(network, new InetSocketAddress(address, port), this);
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

  TaskThread getTaskThread() {
    return network.getTaskThread();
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

  int preAuthSessionCount() {
    return preAuthCount;
  }

  @Override
  public void incomingConnection(SocketConnectionListener connection_listener, InetAddress remote_address) {
    if (preAuthCount >= maxPreAuthSessions || preAuthByIp.getOrDefault(remote_address, 0) >= maxPreAuthPerIp) {
      logPreAuthLimitWarning();
      this.connection_listener.rejectConnection();
      return;
    }
    int id = current_id++;
    this.connection_listener.acceptFramedConnection(
        RESPONSE_CODEC,
        REQUEST_CODEC,
        channel -> {
          MatchmakingSession session = new MatchmakingSession(this, channel, remote_address, id);
          preAuthCount++;
          preAuthByIp.merge(remote_address, 1, Integer::sum);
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

  void releasePreAuthSlot(InetAddress remoteAddress) {
    int ipCount = preAuthByIp.getOrDefault(remoteAddress, 0);
    if (preAuthCount < 1 || ipCount < 1) {
      throw new IllegalStateException("Pre-authentication session slot was not held");
    }
    preAuthCount--;
    if (ipCount == 1) {
      preAuthByIp.remove(remoteAddress);
    } else {
      preAuthByIp.put(remoteAddress, ipCount - 1);
    }
  }

  void logAuthOverload(String reason) {
    long now = System.nanoTime();
    if (tryLogWarning(lastAuthOverloadWarningNanos, now)) {
      logger.log(
          Level.WARNING,
          "Authentication rejected ({0}) at PBKDF2 capacity: {1}",
          new Object[] {reason, database.passwordHashStats()});
    }
  }

  private void logPreAuthLimitWarning() {
    if (tryLogWarning(lastPreAuthLimitWarningNanos, System.nanoTime())) {
      logger.warning("Rejected matchmaking connection because the pre-authentication limit is full");
    }
  }

  private static boolean tryLogWarning(AtomicLong lastWarningNanos, long now) {
    while (true) {
      long previous = lastWarningNanos.get();
      if (previous != Long.MIN_VALUE && now - previous < WARNING_INTERVAL_NANOS) {
        return false;
      }
      if (lastWarningNanos.compareAndSet(previous, now)) {
        return true;
      }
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
    preAuthByIp.clear();
    preAuthCount = 0;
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

  private static int positiveSystemProperty(String name, int defaultValue) {
    String value = System.getProperty(name);
    if (value == null) {
      return defaultValue;
    }
    try {
      int limit = Integer.parseInt(value);
      if (limit < 1) {
        throw new IllegalArgumentException(name + " must be positive");
      }
      return limit;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(name + " must be an integer", e);
    }
  }

  public static void main(String[] args) {
    try {
      Deterministic deterministic = new NotDeterministic();
      try (DBUtils dbUtils = DBUtils.connect(DBUtils.DEFAULT_SQLITE_URL, null, null);
          NetworkSelector network = new NetworkSelector(deterministic, TlsConfig.systemDefault());
          MatchmakingServer server =
              new MatchmakingServer(
                  network,
                  null,
                  MatchmakingConstants.MATCHMAKING_SERVER_PORT,
                  new DBInterface(dbUtils),
                  positiveSystemProperty(MAX_PRE_AUTH_SESSIONS_PROPERTY, DEFAULT_MAX_PRE_AUTH_SESSIONS),
                  positiveSystemProperty(MAX_PRE_AUTH_PER_IP_PROPERTY, DEFAULT_MAX_PRE_AUTH_PER_IP))) {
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
