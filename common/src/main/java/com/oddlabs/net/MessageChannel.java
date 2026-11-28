package com.oddlabs.net;

/// Transport-agnostic bidirectional channel exchanging typed protocol messages.
public interface MessageChannel<OUT, IN> extends AutoCloseable {
  void send(OUT message);

  void send(EncodedMessage<OUT> encoded);

  boolean isConnected();

  @Override
  void close();
}
