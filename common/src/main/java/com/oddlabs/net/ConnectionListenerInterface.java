package com.oddlabs.net;

import java.io.IOException;
import java.net.InetAddress;

/// Callback handler for events emitted by a {@link SocketConnectionListener}.
public interface ConnectionListenerInterface {
  void error(SocketConnectionListener listener, IOException e);

  void incomingConnection(SocketConnectionListener listener, InetAddress address);
}
